// Run with --expose-internals: parses the shipped scripts with the parser bundled in Node, as ES5.
const fs = require('node:fs');
const acorn = require('internal/deps/acorn/acorn/dist/acorn');
for (const name of process.argv.slice(2)) {
  let code = fs.readFileSync(name, 'utf8');
  if (name.endsWith('.html')) code = (code.match(/<script>[\s\S]*?<\/script>/g) || []).map((s) => s.slice(8, -9)).join('\n');
  try {
    acorn.parse(code, { ecmaVersion: 5 });
  } catch (error) {
    console.error(`${name}: ${error.message}`);
    process.exitCode = 1;
  }
}
