import assert from 'node:assert/strict';
import { test } from 'node:test';

import { AndroidConfig } from 'expo/config-plugins';

import { readDeepLink, setDeepLink } from '../build/android/deepLinks';


type AndroidManifest = AndroidConfig.Manifest.AndroidManifest;

/** Expo's generated manifest, with the main activity's launcher filter. */
const manifest = (): AndroidManifest => ({
  manifest: {
    $: { 'xmlns:android': 'http://schemas.android.com/apk/res/android' },
    queries: [],
    application: [
      {
        $: { 'android:name': '.MainApplication' },
        activity: [
          {
            $: { 'android:name': '.MainActivity', 'android:exported': 'true' },
            'intent-filter': [
              {
                action: [{ $: { 'android:name': 'android.intent.action.MAIN' } }],
                category: [{ $: { 'android:name': 'android.intent.category.LAUNCHER' } }],
              },
            ],
          },
        ],
      },
    ],
  },
});

const KEY = 'com.example.sdk.DEEP_LINK';

const link = (value: string) => {
  const url = readDeepLink(value, 'test: link');
  assert.ok(url);
  return url;
};

const addLink = (manifest: AndroidManifest, url?: ReturnType<typeof link>) => setDeepLink(manifest, KEY, url);

const viewFilters = (result: AndroidManifest) =>
  (AndroidConfig.Manifest.getMainActivityOrThrow(result)['intent-filter'] ?? []).filter((filter) =>
    filter.action?.some((action) => action.$['android:name'] === 'android.intent.action.VIEW'),
  );

test('the link goes in the meta-data under its key, and the main activity opens it', () => {
  const result = addLink(manifest(), link('myapp://call'));
  const application = AndroidConfig.Manifest.getMainApplicationOrThrow(result);
  assert.deepEqual(AndroidConfig.Manifest.getMainApplicationMetaDataValue(result, KEY), 'myapp://call');
  assert.ok(application['meta-data']);
  assert.deepEqual(viewFilters(result), [
    {
      action: [{ $: { 'android:name': 'android.intent.action.VIEW' } }],
      category: [{ $: { 'android:name': 'android.intent.category.DEFAULT' } }],
      data: [{ $: { 'android:scheme': 'myapp', 'android:host': 'call' } }],
    },
  ]);
  // The launcher filter stays.
  assert.equal(AndroidConfig.Manifest.getMainActivityOrThrow(result)['intent-filter']?.length, 2);
});

test("a path becomes the filter's path prefix", () => {
  const [filter] = viewFilters(addLink(manifest(), link('myapp://open/call')));
  assert.deepEqual(filter.data, [{ $: { 'android:scheme': 'myapp', 'android:host': 'open', 'android:pathPrefix': '/call' } }]);
});

test('a second prebuild adds nothing more', () => {
  const url = link('myapp://call');
  const result = addLink(addLink(manifest(), url), url);
  assert.equal(viewFilters(result).length, 1);
  assert.equal(AndroidConfig.Manifest.getMainApplicationOrThrow(result)['meta-data']?.length, 1);
});

test('changing the URL replaces only its exact generated filter, duplicates included', () => {
  const result = addLink(manifest(), link('myapp://old/path'));
  const activity = AndroidConfig.Manifest.getMainActivityOrThrow(result);
  const old = structuredClone(viewFilters(result)[0]);
  const unrelated: AndroidConfig.Manifest.ManifestIntentFilter[] = [
    { ...structuredClone(old), data: [{ $: { 'android:scheme': 'myapp', 'android:host': 'other' } }] },
    { ...structuredClone(old), data: [{ $: { 'android:scheme': 'myapp', 'android:host': 'old', 'android:pathPrefix': '/other' } }] },
    { ...structuredClone(old), category: [...old.category!, { $: { 'android:name': 'android.intent.category.BROWSABLE' } }] },
    { ...structuredClone(old), $: { 'android:autoVerify': 'true' } },
  ];
  activity['intent-filter']!.push(structuredClone(old), ...unrelated);
  const application = AndroidConfig.Manifest.getMainApplicationOrThrow(result);

  addLink(result, link('myapp://new/path&more'));
  assert.deepEqual(viewFilters(result).slice(0, -1), unrelated);
  assert.deepEqual(viewFilters(result).at(-1)?.data, [{ $: {
    'android:scheme': 'myapp', 'android:host': 'new', 'android:pathPrefix': '/path&more',
  } }]);
  assert.equal(application['meta-data']!.filter((entry) => entry.$['android:name'] === KEY).length, 1);
});

test('legacy filters without matching recorded ownership are preserved', () => {
  const result = addLink(manifest(), link('oldapp://call'));
  const legacy = structuredClone(viewFilters(result)[0]);
  const application = AndroidConfig.Manifest.getMainApplicationOrThrow(result);
  application['meta-data']![0].$['android:value'] = 'currentapp://call';
  addLink(result, link('newapp://call'));
  assert.deepEqual(viewFilters(result)[0], legacy);
});

test('a manifest without the main activity fails', () => {
  const empty: AndroidManifest = { manifest: { $: { 'xmlns:android': '' }, queries: [], application: [{ $: { 'android:name': '.App' } }] } };
  assert.throws(() => addLink(empty, link('myapp://call')), /MainActivity/);
});

test('a link is optional, and split for the manifest', () => {
  assert.equal(readDeepLink(undefined, 'test: link'), undefined);
  assert.deepEqual(readDeepLink('myapp://call', 'test: link'), { value: 'myapp://call', scheme: 'myapp', host: 'call' });
  assert.deepEqual(readDeepLink('my-app.v2://call/', 'test: link'), { value: 'my-app.v2://call/', scheme: 'my-app.v2', host: 'call' });
  assert.deepEqual(readDeepLink('myapp://open/call', 'test: link'), { value: 'myapp://open/call', scheme: 'myapp', host: 'open', path: '/call' });
});

test("a link Android can't match, or with a query, fails with its label", () => {
  for (const bad of ['MyApp://call', 'myapp://Call', 'myapp:call', 'myapp://call?x=1', 'myapp://call#top', 'myapp://', 42, '']) {
    assert.throws(() => readDeepLink(bad, 'test: link'), /test: link must be a lowercase deep link/, String(bad));
  }
});

test('removing the link removes its meta-data and filter', () => {
  const result = addLink(manifest(), link('myapp://call'));
  addLink(result);
  assert.equal(AndroidConfig.Manifest.getMainApplicationMetaDataValue(result, KEY), null);
  assert.deepEqual(viewFilters(result), []);
});

test("a recorded value that isn't a link of ours is left alone, and replaced", () => {
  const result = manifest();
  const application = AndroidConfig.Manifest.getMainApplicationOrThrow(result);
  AndroidConfig.Manifest.addMetaDataItemToMainApplication(application, KEY, 'https://example.com/call?x=1');
  addLink(result, link('myapp://call'));
  assert.equal(AndroidConfig.Manifest.getMainApplicationMetaDataValue(result, KEY), 'myapp://call');
  assert.equal(viewFilters(result).length, 1);
  assert.equal(application['meta-data']!.filter((entry) => entry.$['android:name'] === KEY).length, 1);
});
