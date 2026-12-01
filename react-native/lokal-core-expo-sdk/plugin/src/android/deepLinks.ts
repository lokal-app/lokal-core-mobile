import { AndroidConfig } from 'expo/config-plugins';
import { isDeepStrictEqual } from 'node:util';

type AndroidManifest = AndroidConfig.Manifest.AndroidManifest;
type IntentFilter = AndroidConfig.Manifest.ManifestIntentFilter;

/** A deep link an SDK opens the app with, such as "myapp://call", split for the manifest. */
export type DeepLink = { value: string; scheme: string; host: string; path?: string };

/**
 * An app.json deep link, such as "myapp://call", or undefined when it's not set. Lowercase, as Android matches the
 * scheme and host exactly, and no query: the SDK adds its own. [label] names the option in the error, such as
 * "withLokalCalling: callUrl".
 */
export function readDeepLink(value: unknown, label: string): DeepLink | undefined {
  if (value === undefined) return undefined;
  const match = typeof value === 'string' ? /^([a-z][a-z0-9+.-]*):\/\/([a-z0-9.-]+)(\/[^?#\s]*)?$/.exec(value) : null;
  if (!match) throw new Error(`${label} must be a lowercase deep link with no query, such as "myapp://call".`);
  const path = match[3] && match[3] !== '/' ? match[3] : undefined;
  return { value: match[0], scheme: match[1], host: match[2], ...(path ? { path } : {}) };
}

/**
 * Names an SDK's deep link in the application's meta-data [key], where the SDK reads it (`HostApp.manifestValue`),
 * and lets the main activity open it. Without [link], both go. A prebuild without `--clean` keeps the last run's
 * manifest, so the filter for the link recorded under [key] is removed first: a changed or removed link leaves
 * nothing behind. Filters the app added itself stay, even when they look alike.
 */
export function setDeepLink(manifest: AndroidManifest, key: string, link?: DeepLink): AndroidManifest {
  const activity = AndroidConfig.Manifest.getMainActivityOrThrow(manifest);
  const application = AndroidConfig.Manifest.getMainApplicationOrThrow(manifest);
  const previous = recordedDeepLink(manifest, key);
  const old = previous && deepLinkFilter(previous);
  const filters = (activity['intent-filter'] ?? []).filter((filter) => !old || !isDeepStrictEqual(filter, old));
  if (link) {
    AndroidConfig.Manifest.addMetaDataItemToMainApplication(application, key, link.value);
    const filter = deepLinkFilter(link);
    if (!filters.some((existing) => isDeepStrictEqual(existing, filter))) filters.push(filter);
  } else {
    AndroidConfig.Manifest.removeMetaDataItemFromMainApplication(application, key);
  }
  activity['intent-filter'] = filters;
  return manifest;
}

/** The link the last prebuild recorded under [key]. Undefined when there's none, or it isn't one of ours to read. */
function recordedDeepLink(manifest: AndroidManifest, key: string): DeepLink | undefined {
  const recorded = AndroidConfig.Manifest.getMainApplicationMetaDataValue(manifest, key);
  try {
    return recorded ? readDeepLink(recorded, key) : undefined;
  } catch {
    return undefined;
  }
}

function deepLinkFilter(link: DeepLink): IntentFilter {
  const data: Record<string, string> = { 'android:scheme': link.scheme, 'android:host': link.host };
  if (link.path) data['android:pathPrefix'] = link.path;
  return {
    action: [{ $: { 'android:name': 'android.intent.action.VIEW' } }],
    category: [{ $: { 'android:name': 'android.intent.category.DEFAULT' } }],
    data: [{ $: data }],
  };
}
