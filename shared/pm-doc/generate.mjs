import { readFileSync, writeFileSync, mkdirSync, existsSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const repo = resolve(here, '../..');
const schema = JSON.parse(readFileSync(resolve(here, 'schema.json'), 'utf8'));

const hasChinese = (value) => typeof value === 'string' && /[\u3400-\u9fff]/u.test(value);

for (const [key, tone] of Object.entries(schema.tones ?? {})) {
  if (!hasChinese(tone.label)) throw new Error('Missing Chinese tone label: ' + key);
}
for (const toneKey of schema.cardTones ?? []) {
  if (!schema.tones?.[toneKey]) throw new Error('Unknown cardTone: ' + toneKey);
}
for (const [key, block] of Object.entries(schema.blocks ?? {})) {
  if (!hasChinese(block.label)) throw new Error('Missing Chinese block label: ' + key);
}
for (const [key, preset] of Object.entries(schema.presets ?? {})) {
  if (!hasChinese(preset.label)) throw new Error('Missing Chinese preset label: ' + key);
  for (const b of preset.blocks ?? []) {
    if (!schema.blocks?.[b]) throw new Error(`Unknown block "${b}" in preset "${key}"`);
  }
}

const template = readFileSync(resolve(here, 'protocol.ts.template'), 'utf8');
const schemaJsonPretty = JSON.stringify(schema, null, 2);

const renderTs = (actionImport) =>
  template
    .replace('__ACTION_IMPORT__', actionImport)
    .replace('__SCHEMA__', schemaJsonPretty);

const kotlin = [
  '// Generated from shared/pm-doc/schema.json; do not edit.',
  'package cn.partialy.pm.pmdoc',
  '',
  'internal object PmDocSchema {',
  `    const val VERSION = ${schema.schemaVersion}`,
  `    val VALID_TONES: Set<String> = setOf(${Object.keys(schema.tones).map((k) => `"${k}"`).join(', ')})`,
  `    val VALID_CARD_TONES: Set<String> = setOf(${schema.cardTones.map((k) => `"${k}"`).join(', ')})`,
  `    val KNOWN_BLOCKS: Set<String> = setOf(${Object.keys(schema.blocks).map((k) => `"${k}"`).join(', ')})`,
  `    val JSON = """${JSON.stringify(schema)}"""`,
  '}',
  '',
].join('\n');

const outputs = [
  ['server/src/shared/pmDoc/protocol.ts', renderTs('../pmAction/protocol')],
  ['server/admin/src/shared/pmDoc/protocol.ts', renderTs('../pmAction/protocol')],
  ['yixi/src/shared/pmDoc/protocol.ts', renderTs('../../action/protocol')],
  ['pm/app/src/main/java/cn/partialy/pm/pmdoc/PmDocSchema.kt', kotlin],
];

const check = process.argv.includes('--check');
for (const [relative, content] of outputs) {
  const target = resolve(repo, relative);
  if (check) {
    if (!existsSync(target) || readFileSync(target, 'utf8').replace(/\r\n/g, '\n') !== content.replace(/\r\n/g, '\n')) {
      console.error('Stale:', relative);
      process.exitCode = 1;
    }
  } else {
    mkdirSync(dirname(target), { recursive: true });
    writeFileSync(target, content, 'utf8');
    console.log('Generated:', relative);
  }
}
