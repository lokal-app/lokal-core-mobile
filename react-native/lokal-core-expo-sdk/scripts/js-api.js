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
// A line is `<entry> <kind> <name><signature>`. Types are gone from compiled JS, so an SDK package never imports one,
// but what a type describes is still there when the app runs: the fields of an object Core hands a listener, the
// values a string can be. A renamed field reads as undefined in an SDK package that's already built. So a type is
// written out. The rule is to record a type exactly or not to take it apart:
//
//   a plain object           `type Name`, and a `field Name.<field>` for each field (`?` when optional, `readonly
//                            Name.<field>` when it can't be assigned). Plain is ordinary fields and methods, written
//                            in this package. An added field is then an added line, a renamed one a removed line.
//   a list of fixed values   `type Name`, and a `value Name <value>` for each, null among them
//   anything else            `type Name = <its declaration>`, whole on one line: a function type, a conditional one,
//                            an interface that extends another package's. Any edit to it is a changed line.
//
// A type the API names must be one of these lines, or a change inside it would show nowhere: the dump fails on a type
// of this package that isn't exported. One that's only another name for a type, as the plugin's AndroidManifest is for
// Expo's, needn't be: it gets an `alias Name = <the type>` line, which isn't a name to import.
//
// What the lines can't say is which way a type goes. A new required field on a type Core takes, such as the plugin's
// LokalSdk, is an added line that breaks its callers: that one is for whoever reviews the change.

const sdkRoot = path.resolve(__dirname, '..');
const API_FILE = path.join(sdkRoot, 'api', 'react-native-core.api');

/** The package's entry points: what an import of each resolves to, by the name the dump gives it. */
const ENTRIES = [
  { entry: 'core', declarations: 'build/index.d.ts' },
  { entry: 'plugin', declarations: 'plugin/build/index.d.ts' },
];

const HEADER = [
  "// @lokal-dev/react-native-core's JS API. `core` is the package itself, `plugin` is",
  '// @lokal-dev/react-native-core/plugin/build, for SDK packages\' config plugins.',
  '// Written by `npm run api:update`. Within a release line a line here is only ever added.',
];

function dump(root = sdkRoot) {
  const ts = require('typescript');
  const files = ENTRIES.map(({ declarations }) => path.join(root, declarations));
  for (const file of files) if (!fs.existsSync(file)) throw new Error(`${file} is missing: run npm run build first.`);
  const program = ts.createProgram(files, { strictNullChecks: true, skipLibCheck: true, types: [], moduleResolution: ts.ModuleResolutionKind.Bundler, module: ts.ModuleKind.ESNext });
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

  const printer = ts.createPrinter({ removeComments: true });
  // On one line by the printer's own flag, not by squeezing spaces after: 'a  b' is another string than 'a b'.
  const oneLine = (node) => {
    ts.setEmitFlags(node, ts.EmitFlags.SingleLine);
    ts.forEachChild(node, oneLine);
  };
  const printed = (node) => {
    oneLine(node);
    return printer.printNode(ts.EmitHint.Unspecified, node, node.getSourceFile());
  };
  /** Whether [declaration] is this package's own: not TypeScript's library, and not another package's. */
  const isLocal = (declaration) => {
    const file = declaration.getSourceFile();
    return !program.isSourceFileDefaultLibrary(file) && !program.isSourceFileFromExternalLibrary(file) && !file.fileName.includes('/node_modules/');
  };
  const typeDeclarations = (symbol) => (symbol.declarations ?? []).filter((each) => ts.isTypeAliasDeclaration(each) || ts.isInterfaceDeclaration(each));
  /** `<P extends X = Y>` as the type's declaration writes it, or nothing: a default taken away breaks whoever left it out. */
  const parametersOf = (symbol) => {
    const parameters = (typeDeclarations(symbol)[0]?.typeParameters ?? []).map(printed);
    return parameters.length ? `<${parameters.join(', ')}>` : '';
  };
  const isValue = (type) => (type.flags & (ts.TypeFlags.StringLiteral | ts.TypeFlags.NumberLiteral | ts.TypeFlags.BooleanLiteral | ts.TypeFlags.Null | ts.TypeFlags.Undefined)) !== 0;
  const isOrdinaryField = (declaration) =>
    (ts.isPropertySignature(declaration) || ts.isMethodSignature(declaration)) && isLocal(declaration) &&
    (ts.isIdentifier(declaration.name) || ts.isStringLiteral(declaration.name));
  /**
   * The fields of [symbol]'s type when it's a plain object: written in this package as ordinary fields and methods,
   * and nothing else. Anything this can't vouch for (a key of any name, a getter, a type that can be called, one built
   * by `Readonly<…>` or from another package's) gives undefined, and the type is written whole.
   */
  const plainFields = (symbol, type) => {
    if (!(type.flags & (ts.TypeFlags.Object | ts.TypeFlags.Intersection)) || checker.isArrayType(type) || checker.isTupleType(type)) return undefined;
    const parts = type.isIntersection() ? type.types : [type];
    if (parts.some((part) => !(part.flags & ts.TypeFlags.Object) || ((part.objectFlags ?? 0) & ts.ObjectFlags.Mapped) !== 0)) return undefined;
    if (type.getCallSignatures().length || type.getConstructSignatures().length || checker.getIndexInfosOfType(type).length) return undefined;
    const fields = checker.getPropertiesOfType(type);
    // Each field as it's written, once (or a method, once for each way to call it), and not one TypeScript worked out:
    // a field that comes through `extends Readonly<…>` or `extends Box<string>` has no declaration that reads as it is.
    const asWritten = (field) => {
      const declarations = field.declarations ?? [];
      return !(field.flags & ts.SymbolFlags.Transient) && declarations.length > 0 && declarations.every(isOrdinaryField) &&
        (declarations.length === 1 || declarations.every(ts.isMethodSignature));
    };
    if (!fields.every(asWritten)) return undefined;
    // With no fields at all, it's an object only if it's written as one: `{}`, or an interface that extends nothing.
    const writtenAsObject = typeDeclarations(symbol).every((declaration) =>
      ts.isInterfaceDeclaration(declaration) ? !declaration.heritageClauses?.length : ts.isTypeLiteralNode(declaration.type));
    return fields.length || writtenAsObject ? fields : undefined;
  };
  /** A field's lines, as its declaration reads: the text is the same in every checkout, which the checker's isn't. */
  const fieldLines = (name, field) => field.declarations.map((declaration) => {
    const readonly = ts.getCombinedModifierFlags(declaration) & ts.ModifierFlags.Readonly ? 'readonly ' : '';
    const text = printed(declaration).replace(/;$/, '');
    return `field ${readonly}${name}.${readonly ? text.replace(/^readonly /, '') : text}`;
  });
  /** A type's lines: see the top of this file for the three forms. */
  const typeLines = (name, symbol, node) => {
    if (symbol.flags & ts.SymbolFlags.Enum) {
      // With what each member is when the app runs: "RED", or the number its place gives it.
      return [`type ${name}`, ...checker.getExportsOfModule(symbol)
        .map((member) => `value ${name} ${member.name} = ${JSON.stringify(checker.getConstantValue(member.valueDeclaration))}`)];
    }
    const header = `type ${name}${parametersOf(symbol)}`;
    const type = checker.getDeclaredTypeOfSymbol(symbol);
    const values = type.isUnion() ? type.types : [type];
    if (values.every(isValue) && values.some((value) => value.isLiteral() || (value.flags & ts.TypeFlags.BooleanLiteral) !== 0)) {
      return [header, ...values.map((value) => `value ${name} ${typeText(value, node)}`)];
    }
    const fields = plainFields(symbol, type);
    // A field marked @internal isn't API here either, as a class's isn't.
    if (fields) return [header, ...fields.filter((field) => !isHidden(field)).flatMap((field) => fieldLines(name, field))];
    // Whole, as its declaration reads: nothing of it is left out, and any edit to it is a changed line.
    const whole = typeDeclarations(symbol).map((declaration) => {
      if (ts.isTypeAliasDeclaration(declaration)) return printed(declaration.type);
      const heritage = (declaration.heritageClauses ?? []).map((clause) => printed(clause).trim()).join(' ');
      const members = declaration.members.map(printed);
      return `interface ${heritage ? `${heritage} ` : ''}${members.length ? `{ ${members.join(' ')} }` : '{}'}`;
    });
    return [`${header} = ${whole.join(' & ')}`];
  };

  const lines = [];
  /** `<entry>: <Name> uses <Type>` for each type of this package that the API names and no line records. */
  const unlisted = [];
  ENTRIES.forEach(({ entry }, index) => {
    const source = program.getSourceFile(files[index]);
    const module = checker.getSymbolAtLocation(source);
    const resolved = (symbol) => (symbol.flags & ts.SymbolFlags.Alias ? checker.getAliasedSymbol(symbol) : symbol);
    const exports = module ? checker.getExportsOfModule(module) : [];
    const listed = new Set(exports.map(resolved));
    const walked = new Set();
    const walk = (node, from) => {
      if (walked.has(node)) return;
      walked.add(node);
      // What's private or internal isn't API, and neither is what it names.
      const modifiers = ts.canHaveModifiers(node) ? ts.getCombinedModifierFlags(node) : 0;
      if (modifiers & (ts.ModifierFlags.Private | ts.ModifierFlags.Protected) || ts.getJSDocTags(node).some((tag) => tag.tagName.text === 'internal')) return;
      // A type by its name, or as `import("./file").Name`, which is how tsc writes one the file doesn't import.
      const named = ts.isTypeReferenceNode(node) ? node.typeName : ts.isExpressionWithTypeArguments(node) ? node.expression
        : ts.isTypeQueryNode(node) ? node.exprName : ts.isImportTypeNode(node) ? node.qualifier : undefined;
      const symbol = named && checker.getSymbolAtLocation(named);
      const target = symbol && resolved(symbol);
      const declarations = target?.declarations ?? [];
      if (target && !(target.flags & ts.SymbolFlags.TypeParameter) && declarations.length && declarations.every(isLocal) && !listed.has(target)) {
        // Only another name for a type: the name gets a line saying which, and what it names is looked at in its place.
        const renames = declarations.length === 1 && ts.isTypeAliasDeclaration(declarations[0]) && !declarations[0].typeParameters?.length && ts.isTypeReferenceNode(declarations[0].type);
        if (renames) {
          lines.push(`${entry} alias ${target.name} = ${printed(declarations[0].type)}`);
          walk(declarations[0].type, from);
        } else {
          unlisted.push(`${entry}: ${from} uses ${target.name}`);
        }
      }
      ts.forEachChild(node, (child) => walk(child, from));
    };
    for (const exported of exports) {
      const symbol = resolved(exported);
      (symbol.declarations ?? []).filter(isLocal).forEach((declaration) => walk(declaration, exported.name));
      const name = exported.name;
      const node = symbol.valueDeclaration ?? symbol.declarations?.[0] ?? source;
      const add = (line) => lines.push(`${entry} ${line}`);
      const types = ts.SymbolFlags.TypeAlias | ts.SymbolFlags.Interface | ts.SymbolFlags.Enum;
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
      } else if (!(symbol.flags & types)) {
        add(`other ${name}`);
      }
      // A name can be a value and a type at once, a const and a type alias of one name: it gets both sets of lines.
      // A class is its own type already, and an interface of its name is in its members above.
      if (symbol.flags & types && !(symbol.flags & ts.SymbolFlags.Class)) typeLines(name, symbol, node).forEach(add);
    }
  });
  // The checker writes a type the file doesn't import as import("<this checkout's path>").Name, so the line would
  // differ from one machine to the next.
  const placed = lines.filter((line) => /import\("\//.test(line));
  if (placed.length) {
    throw new Error(`These lines name a type by a path on this machine:\n${placed.map((line) => `  ${line}`).join('\n')}\nImport the type by name where it's used.`);
  }
  if (unlisted.length) {
    throw new Error(`The API names types this package doesn't export, so a change inside them would show nowhere:\n${[...new Set(unlisted)].sort().map((line) => `  ${line}`).join('\n')}\nExport each from its entry point, or write it in place.`);
  }
  return [...HEADER, ...[...new Set(lines)].sort()].join('\n') + '\n';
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
