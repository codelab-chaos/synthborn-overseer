#!/usr/bin/env node

const fs = require("fs");
const path = require("path");

const repoRoot = path.resolve(__dirname, "..");
const defaultAssetsRoot = path.resolve(repoRoot, "../synthborn-basecamp/_Assets");
const assetsRoot = path.resolve(process.argv[2] || defaultAssetsRoot);
const output = path.resolve(process.argv[3] || path.join(repoRoot, "overseer-docs/assets-files.txt"));

function walk(dir, out) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      walk(full, out);
    } else if (entry.isFile()) {
      out.push(path.relative(assetsRoot, full).split(path.sep).join("/"));
    }
  }
}

if (!fs.existsSync(assetsRoot) || !fs.statSync(assetsRoot).isDirectory()) {
  console.error(`Assets root not found: ${assetsRoot}`);
  process.exit(1);
}

const files = [];
walk(assetsRoot, files);
files.sort((a, b) => a.localeCompare(b));

fs.mkdirSync(path.dirname(output), { recursive: true });
fs.writeFileSync(output, files.join("\n") + "\n", "utf8");
console.log(`indexed ${files.length} files -> ${path.relative(repoRoot, output)}`);
