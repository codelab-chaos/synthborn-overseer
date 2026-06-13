#!/usr/bin/env node
"use strict";

const path = require("node:path");
const { spawnSync } = require("node:child_process");

const REPO_ROOT = path.resolve(__dirname, "..");
const DEPLOY = path.join(REPO_ROOT, "tools", "deploy.js");

function usage() {
  console.log(`Usage:
  node tools/overseer-dev.js [deploy] [options]
  node tools/overseer-dev.js status
  node tools/overseer-dev.js stop
  node tools/overseer-dev.js start [options]
  node tools/overseer-dev.js logs [-n N]
  node tools/overseer-dev.js grep <pattern> [-n N]

Compatibility wrapper for:
  node tools/deploy.js restart

Options:
  --max-ram <GB>      Default: 6
  --min-ram <GB>
  --skip-running-check
  --no-verify
  --help, -h
`);
}

function run(args) {
  const res = spawnSync(process.execPath, [DEPLOY, ...args], {
    cwd: REPO_ROOT,
    stdio: "inherit",
    env: process.env,
  });
  if (res.status !== 0) process.exit(res.status);
}

function main(argv) {
  if (argv.includes("--help") || argv.includes("-h")) {
    usage();
    return;
  }
  const command = argv[0] && !argv[0].startsWith("-") ? argv[0] : "deploy";
  const rest = command === argv[0] ? argv.slice(1) : argv;

  switch (command) {
    case "deploy":
    case "restart":
      run(["restart", ...rest]);
      break;
    case "status":
    case "stop":
    case "start":
    case "logs":
    case "tail":
    case "grep":
    case "verify":
    case "newest":
      run([command, ...rest]);
      break;
    default:
      throw new Error(`Unknown command: ${command}`);
  }
}

try {
  main(process.argv.slice(2));
} catch (err) {
  console.error(`overseer-dev: ${err.message}`);
  process.exit(1);
}
