#!/usr/bin/env node
"use strict";

const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const { spawnSync } = require("node:child_process");

const config = require("../lib/deploy-config");

function main(argv) {
  const opts = parseArgs(argv);
  loadRemoteEnv(config.repoRoot);
  const target = resolveTarget(opts.target);
  const mode = opts.local ? "local" : "remote";

  if (opts.help) {
    usage(target);
    return;
  }

  if (mode === "local") clearLocal(target, opts);
  else clearRemote(target, opts);
}

function usage(target) {
  const targetNames = Object.keys(config.targets || {});
  console.log(`Usage:
  node tools/server/clear-conversations.js [--target ${target.id}] [--remote|--local] [--dry-run]

Backs up all SynthOverseer conversation history for a save and recreates an empty
conversations directory. Restart the server after running so the in-memory
ConversationStore cache reloads cleanly.

Targets: ${targetNames.join(", ")}
Selected: target=${target.id} save=${target.saveName}
`);
}

function parseArgs(argv) {
  const opts = { target: null, local: false, dryRun: false, help: false };
  for (let i = 0; i < argv.length; i += 1) {
    const arg = argv[i];
    switch (arg) {
      case "-h":
      case "--help":
        opts.help = true;
        break;
      case "--target":
      case "-t":
        opts.target = value(argv, ++i, arg);
        break;
      case "--local":
        opts.local = true;
        break;
      case "--remote":
        opts.local = false;
        break;
      case "--dry-run":
        opts.dryRun = true;
        break;
      default:
        throw new Error(`Unknown argument: ${arg}`);
    }
  }
  return opts;
}

function value(argv, index, flag) {
  const raw = argv[index];
  if (!raw || raw.startsWith("-")) throw new Error(`${flag} requires a value`);
  return raw;
}

function resolveTarget(targetId) {
  const id = targetId || config.defaultTarget || "default";
  const target = config.targets && config.targets[id];
  if (!target) {
    throw new Error(`Unknown target "${id}". Known targets: ${Object.keys(config.targets || {}).join(", ")}`);
  }
  return { ...target, id };
}

function loadRemoteEnv(repoRoot) {
  const file = path.join(repoRoot, "remote-host.env");
  if (!fs.existsSync(file)) return;
  for (const raw of fs.readFileSync(file, "utf8").split(/\r?\n/)) {
    const line = raw.trim();
    if (!line || line.startsWith("#")) continue;
    const eq = line.indexOf("=");
    if (eq <= 0) continue;
    const key = line.slice(0, eq).trim();
    let val = line.slice(eq + 1).trim();
    if ((val.startsWith('"') && val.endsWith('"')) || (val.startsWith("'") && val.endsWith("'"))) {
      val = val.slice(1, -1);
    }
    if (process.env[key] === undefined) process.env[key] = val;
  }
}

function clearRemote(target, opts) {
  const saves = process.env.HYTALE_REMOTE_SAVES;
  if (!saves) throw new Error("Set HYTALE_REMOTE_SAVES in remote-host.env");
  const saveDir = `${saves}/${target.saveName}`;
  const modDir = `${saveDir}/mods/synthoverseer`;
  const command = `
set -e
MOD_DIR=${shQuote(modDir)}
CONV="$MOD_DIR/conversations"
STAMP=$(date +%Y%m%d-%H%M%S)
BACKUP="$MOD_DIR/conversations.backup-$STAMP"
if [ ! -d "$CONV" ]; then
  mkdir -p "$CONV"
  echo "no conversations directory; created $CONV"
  exit 0
fi
COUNT=$(find "$CONV" -maxdepth 1 -type f | wc -l | tr -d ' ')
if [ "${opts.dryRun ? "true" : "false"}" = "true" ]; then
  echo "dry-run: would move $CONV -> $BACKUP ($COUNT file(s))"
  exit 0
fi
mv "$CONV" "$BACKUP"
mkdir -p "$CONV"
echo "backup=$BACKUP"
echo "cleared=$CONV"
echo "files=$COUNT"
`.trim();
  process.stdout.write(ssh(command));
}

function clearLocal(target, opts) {
  const saves = target.localSavesRoot || defaultLocalSavesRoot();
  const modDir = path.join(saves, target.saveName, "mods", "synthoverseer");
  const conv = path.join(modDir, "conversations");
  const backup = path.join(modDir, `conversations.backup-${timestamp()}`);
  if (!fs.existsSync(conv)) {
    if (!opts.dryRun) fs.mkdirSync(conv, { recursive: true });
    console.log(`no conversations directory; ${opts.dryRun ? "would create" : "created"} ${conv}`);
    return;
  }
  const files = fs.readdirSync(conv).filter((name) => fs.statSync(path.join(conv, name)).isFile());
  if (opts.dryRun) {
    console.log(`dry-run: would move ${conv} -> ${backup} (${files.length} file(s))`);
    return;
  }
  fs.renameSync(conv, backup);
  fs.mkdirSync(conv, { recursive: true });
  console.log(`backup=${backup}`);
  console.log(`cleared=${conv}`);
  console.log(`files=${files.length}`);
}

function defaultLocalSavesRoot() {
  if (process.platform === "win32") {
    return path.join(process.env.APPDATA || os.homedir(), "Hytale", "UserData", "Saves");
  }
  if (process.platform === "darwin") {
    return path.join(os.homedir(), "Library", "Application Support", "Hytale", "UserData", "Saves");
  }
  return path.join(os.homedir(), ".local", "share", "Hytale", "UserData", "Saves");
}

function timestamp() {
  const d = new Date();
  const pad = (n) => String(n).padStart(2, "0");
  return `${d.getFullYear()}${pad(d.getMonth() + 1)}${pad(d.getDate())}-${pad(d.getHours())}${pad(d.getMinutes())}${pad(d.getSeconds())}`;
}

function ssh(command) {
  const target = process.env.HYTALE_REMOTE_SSH
    || `${process.env.HYTALE_REMOTE_USER}@${process.env.HYTALE_REMOTE_HOST}`;
  if (!target || target.includes("undefined")) {
    throw new Error("Set HYTALE_REMOTE_SSH or HYTALE_REMOTE_USER + HYTALE_REMOTE_HOST in remote-host.env");
  }
  const sshConfig = path.join(os.homedir(), ".ssh", "config");
  const args = fs.existsSync(sshConfig) ? ["-F", sshConfig, target, command] : [target, command];
  const res = spawnSync("ssh", args, { encoding: "utf8" });
  if (res.status !== 0) {
    throw new Error((res.stderr || res.stdout || `ssh failed with exit code ${res.status}`).trim());
  }
  return res.stdout || "";
}

function shQuote(value) {
  return `'${String(value).replace(/'/g, "'\"'\"'")}'`;
}

try {
  main(process.argv.slice(2));
} catch (err) {
  console.error(`clear-conversations: ${err.message}`);
  process.exit(1);
}
