const fs = require('node:fs');
const path = require('node:path');

// Core's JS API as one line per declaration: what Lokal SDK packages and apps import from this package.
//
//   node scripts/js-api.js          checks api/react-native-core.api against the built declarations
//   node scripts/js-api.js --update writes it
//
// It's the JS side of the Kotlin API dumps (kmp/**/api/): committed, compared at release by
// scripts/check-api-since-release.sh, and shipped in the package, where Core's config plugin checks each SDK
// package's imports against it. An SDK package ships compiled JS, so a name it imports that this package no longer
// has only fails when the app runs it.
//
// A line is `<entry> <kind> <name><signature>`. A type is listed by name alone: types are gone from compiled JS, and
// a change inside one can't break an SDK package that's already built.

const sdkRoot = path.resolve(__dirname, '..');
const API_FILE = path.join(sdkRoot, 'api', 'react-native-core.api');

/** The package's entry points: what an import of each resolves to, by the name the dump gives it. */
const ENTRIES = [
  { entry: 'core', declarations: 'build/index.d.ts' },
  { entry: 'plugin', declarations: 'plugin/build/index.d.ts' },
];

const HEADER = [
  "// @lokal-app/react-native-core's JS API. `core` is the package itself, `plugin` is",
  '// @lokal-app/react-native-core/plugin/build, for SDK packages\' config plugins.',
  '// Written by `npm run api:update`. Within a release line a line here is only ever added.',
];

function dump(root = sdkRoot) {
  const ts = require('typescript');
  const files = ENTRIES.map(({ declarations }) => path.join(root, declarations));
  for (const file of files) if (!fs.existsSync(file)) throw new Error(`${file} is missing: run npm run build first.`);
  const program = ts.createProgram(files, { skipLibCheck: true, types: [], moduleResolution: ts.ModuleResolutionKind.Bundler, module: ts.ModuleKind.ESNext });
  const checker = program.getTypeChecker();
  const flags = ts.TypeFormatFlags.NoTruncation | ts.TypeFormatFlags.WriteArrowStyleSignature;
  const typeText = (type, node) => checker.typeToString(type, node, flags);
  const signatureText = (signature, node) => checker.signatureToString(signature, node, ts.TypeFormatFlags.NoTruncation);

  /** `name(params): result` for each call signature, or `name: type` for anything that isn't callable. */
  const valueLines = (name, type, node) => {
    const signatures = type.getCallSignatures();
    return signatures.length ? signatures.map((signature) => name + signatureText(signature, node)) : [`${name}: ${typeText(type, node)}`];
  };
  const isHidden = (symbol) =>
    (symbol.declarations ?? []).some((declaration) => {
      const modifiers = ts.getCombinedModifierFlags(declaration);
      return (modifiers & (ts.ModifierFlags.Private | ts.ModifierFlags.Protected)) !== 0 || ts.isPrivateIdentifier(declaration.name ?? {});
    }) || symbol.getJsDocTags(checker).some((tag) => tag.name === 'internal');
  const members = (owner, kind, symbols, node) =>
    symbols.filter((member) => !isHidden(member) && member.name !== 'prototype')
      .flatMap((member) => valueLines(`${owner}.${member.name}`, checker.getTypeOfSymbolAtLocation(member, node), node).map((line) => `${kind} ${line}`));

  const lines = [];
  ENTRIES.forEach(({ entry }, index) => {
    const source = program.getSourceFile(files[index]);
    const module = checker.getSymbolAtLocation(source);
    for (const exported of module ? checker.getExportsOfModule(module) : []) {
      const symbol = exported.flags & ts.SymbolFlags.Alias ? checker.getAliasedSymbol(exported) : exported;
      const name = exported.name;
      const node = symbol.valueDeclaration ?? symbol.declarations?.[0] ?? source;
      const add = (line) => lines.push(`${entry} ${line}`);
      if (symbol.flags & ts.SymbolFlags.Class) {
        const type = checker.getDeclaredTypeOfSymbol(symbol);
        const parameters = (type.typeParameters ?? []).map((parameter) => parameter.symbol.name);
        add(`class ${name}${parameters.length ? `<${parameters.join(', ')}>` : ''}`);
        const constructors = checker.getTypeOfSymbolAtLocation(symbol, node).getConstructSignatures()
          .filter((signature) => !signature.declaration || !isHidden({ declarations: [signature.declaration], getJsDocTags: () => [] }));
        constructors.forEach((signature) => add(`constructor ${name}${signatureText(signature, node).replace(/\): [^)]*$/, ')')}`));
        members(name, 'static', checker.getPropertiesOfType(checker.getTypeOfSymbolAtLocation(symbol, node)), node).forEach(add);
        members(name, 'member', checker.getPropertiesOfType(type), node).forEach(add);
      } else if (symbol.flags & ts.SymbolFlags.Function) {
        valueLines(name, checker.getTypeOfSymbolAtLocation(symbol, node), node).forEach((line) => add(`function ${line}`));
      } else if (symbol.flags & ts.SymbolFlags.Variable) {
        const type = checker.getTypeOfSymbolAtLocation(symbol, node);
        // An object written out in place, such as LokalCore, is listed member by member, as a class is.
        const isObjectLiteral = type.getCallSignatures().length === 0 && (type.symbol?.flags ?? 0) & (ts.SymbolFlags.ObjectLiteral | ts.SymbolFlags.TypeLiteral);
        if (isObjectLiteral) {
          add(`const ${name}`);
          members(name, 'member', checker.getPropertiesOfType(type), node).forEach(add);
        } else {
          valueLines(name, type, node).forEach((line) => add(`const ${line}`));
        }
      } else if (symbol.flags & (ts.SymbolFlags.TypeAlias | ts.SymbolFlags.Interface | ts.SymbolFlags.Enum)) {
        add(`type ${name}`);
      } else {
        add(`other ${name}`);
      }
    }
  });
  return [...HEADER, ...lines.sort()].join('\n') + '\n';
}

module.exports = { dump, API_FILE };

if (require.main === module) {
  const actual = dump();
  if (process.argv.includes('--update')) {
    fs.mkdirSync(path.dirname(API_FILE), { recursive: true });
    fs.writeFileSync(API_FILE, actual);
    console.log(`Wrote ${path.relative(sdkRoot, API_FILE)}`);
  } else {
    const expected = fs.existsSync(API_FILE) ? fs.readFileSync(API_FILE, 'utf8') : '';
    if (expected !== actual) {
      const had = new Set(expected.split('\n'));
      const has = new Set(actual.split('\n'));
      const gone = [...had].filter((line) => line && !has.has(line)).map((line) => `- ${line}`);
      const added = [...has].filter((line) => line && !had.has(line)).map((line) => `+ ${line}`);
      console.error(`The package's JS API changed from ${path.relative(sdkRoot, API_FILE)}:\n${[...gone, ...added].join('\n')}\n` +
        'A removed or changed line breaks SDK packages built on the old version. After a deliberate change, run npm run api:update and commit it.');
      process.exit(1);
    }
    console.log("The package's JS API matches api/react-native-core.api.");
  }
}
