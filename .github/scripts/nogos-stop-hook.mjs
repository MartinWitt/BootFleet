// Claude Code Stop hook: runs the ast-grep NoGo rules (sgconfig.yml) on lines added in the
// working tree and sends the agent back once if it hit one. Existing code is never flagged.
import { spawnSync, execSync } from 'node:child_process';
import { readFileSync } from 'node:fs';

const input = JSON.parse(readFileSync(0, 'utf8') || '{}');
if (input.stop_hook_active) process.exit(0); // second pass: the agent may keep it, no loop

const sh = (cmd) => execSync(cmd, { encoding: 'utf8', maxBuffer: 64 << 20 }).trim();
process.chdir(sh('git rev-parse --show-toplevel'));

// file -> Set of added line numbers (new files: every line, marked by null)
const added = new Map();
for (const f of sh('git -c core.quotePath=false ls-files --others --exclude-standard -- "*.java"').split('\n').filter(Boolean)) {
  added.set(f, null);
}
let file;
for (const l of sh('git -c core.quotePath=false diff HEAD -U0 --no-color -- "*.java"').split('\n')) {
  if (l.startsWith('+++ ')) {
    file = l.startsWith('+++ b/') ? l.slice(6) : undefined;
    if (file) added.set(file, new Set());
    continue;
  }
  const m = file && l.match(/^@@ .* \+(\d+)(?:,(\d+))? @@/);
  if (m) for (let i = 0; i < (m[2] === undefined ? 1 : +m[2]); i++) added.get(file).add(+m[1] + i);
}
if (!added.size) process.exit(0);

// ponytail: one command line, no chunking; split the file list if a huge diff ever hits the OS limit
const files = [...added.keys()].map((f) => `"${f}"`).join(' ');
const r = spawnSync(`npx --yes --package @ast-grep/cli@0.51.3 ast-grep scan --json=compact ${files}`, {
  shell: true, encoding: 'utf8', maxBuffer: 64 << 20,
});
let findings;
try {
  findings = JSON.parse(r.stdout); // ast-grep prints [] when clean, so empty output means the tool broke
} catch {
  console.error('nogos-stop-hook: ast-grep failed, skipping check\n' + r.stderr); // fail open
  process.exit(0);
}

const hits = findings
  .map((f) => ({ ...f, line: f.range.start.line + 1, file: f.file.replaceAll('\\', '/') }))
  .filter((f) => added.get(f.file) === null || added.get(f.file)?.has(f.line));
if (!hits.length) process.exit(0);

const reason = [
  'NoGo-Regeln in neuen Zeilen verletzt:',
  ...hits.map((h) => `- ${h.file}:${h.line} [${h.ruleId}]`),
  '',
  ...new Set(hits.map((h) => `[${h.ruleId}] ${h.message}`)),
  '',
  'Korrigieren. Wenn du es bewusst behältst, kurz begründen und erneut beenden.',
].join('\n');
console.log(JSON.stringify({ decision: 'block', reason }));
