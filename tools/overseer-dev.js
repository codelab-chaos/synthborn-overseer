#!/usr/bin/env node
"use strict";

const fs = require("node:fs");
const path = require("node:path");
const { spawnSync } = require("node:child_process");

const REPO_ROOT = path.resolve(__dirname, "..");
const WORKSPACE_ROOT = path.resolve(REPO_ROOT, "..");
const BASECAMP = path.join(WORKSPACE_ROOT, "synthborn-basecamp");
const REMOTE_DEPLOY = path.join(BASECAMP, "tools", "remote-deploy.js");
const REMOTE_SERVER = path.join(BASECAMP, "tools", "server", "remote-server.js");

function usage() {
  console.log(`Usage:
  node tools/overseer-dev.js [deploy] [options]
  node tools/overseer-dev.js status
  node tools/overseer-dev.js stop
  node tools/overseer-dev.js start [options]

Default:
  deploy = build SynthRCON + SynthOverseer, stop overseer-test, deploy, start, verify.

Options passed to deploy/start:
  --max-ram <GB>      Default: 6
  --min-ram <GB>
  --skip-running-check
  --no-verify         Deploy/restart without the setup-line verifier.
  --help, -h
`);
}

function requireBasecamp() {
  if (!fs.existsSync(REMOTE_DEPLOY)) {
    throw new Error(`Expected basecamp deploy tool at ${REMOTE_DEPLOY}`);
  }
}

function run(label, script, args) {
  console.log(`\n== ${label}`);
  console.log(`$ node ${path.relative(REPO_ROOT, script)} ${args.join(" ")}`.trim());
  const res = spawnSync(process.execPath, [script, ...args], {
    cwd: BASECAMP,
    stdio: "inherit",
    env: process.env,
  });
  if (res.status !== 0) {
    throw new Error(`${label} failed with exit code ${res.status}`);
  }
}

function parse(argv) {
  const opts = {
    command: "deploy",
    verify: true,
    maxRamGB: "6",
    passThrough: [],
  };

  const commands = new Set(["deploy", "status", "stop", "start", "restart"]);
  let i = 0;
  if (argv[0] && commands.has(argv[0])) {
    opts.command = argv[0];
    i = 1;
  }

  for (; i < argv.length; i += 1) {
    const arg = argv[i];
    switch (arg) {
      case "-h":
      case "--help":
        opts.help = true;
        return opts;
      case "--no-verify":
        opts.verify = false;
        break;
      case "--max-ram":
        opts.maxRamGB = requireValue(argv, ++i, arg);
        break;
      case "--min-ram":
      case "--skip-running-check":
        opts.passThrough.push(arg);
        if (arg === "--min-ram") opts.passThrough.push(requireValue(argv, ++i, arg));
        break;
      default:
        throw new Error(`Unknown option: ${arg}`);
    }
  }

  return opts;
}

function requireValue(argv, index, flag) {
  const value = argv[index];
  if (!value || value.startsWith("--")) {
    throw new Error(`${flag} requires a value`);
  }
  return value;
}

function main() {
  requireBasecamp();
  const opts = parse(process.argv.slice(2));
  if (opts.help) {
    usage();
    return;
  }

  if (opts.command === "deploy" || opts.command === "restart") {
    const args = ["overseer", "--restart", "--max-ram", opts.maxRamGB, ...opts.passThrough];
    if (opts.verify) args.push("--verify");
    run("build + stop + deploy + start overseer-test", REMOTE_DEPLOY, args);
    return;
  }

  if (opts.command === "status") {
    run("remote status overseer-test", REMOTE_SERVER, ["status", "overseer-test"]);
    return;
  }

  if (opts.command === "stop") {
    run("remote stop overseer-test", REMOTE_SERVER, ["stop", "overseer-test", "--force"]);
    return;
  }

  if (opts.command === "start") {
    run("remote start overseer-test", REMOTE_SERVER, [
      "start",
      "overseer-test",
      "--wait",
      "--max-ram",
      opts.maxRamGB,
      ...opts.passThrough,
    ]);
    return;
  }

  throw new Error(`Unknown command: ${opts.command}`);
}

try {
  main();
} catch (err) {
  console.error(`overseer-dev: ${err.message}`);
  process.exit(1);
}
