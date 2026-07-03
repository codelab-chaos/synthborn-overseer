"use strict";

const path = require("node:path");

const repoRoot = path.resolve(__dirname, "..", "..");
const workspaceRoot = path.resolve(repoRoot, "..");

const kyn = artifact("synthborn-kyn", "SynthUnits");
const overseer = {
  ...artifact("synthborn-overseer", "SynthOverseer"),
  extraFiles: [
    { local: "overseer-config.example.json", remote: "synthoverseer/overseer-config.example.json" },
    { local: "overseer-config.tool-training.example.json", remote: "synthoverseer/overseer-config.tool-training.example.json" },
    { local: "overseer-config.json", remote: "synthoverseer/overseer-config.json", optional: true },
    { local: ".env", remote: "synthoverseer/.env", optional: true },
  ],
};
const terrascape = artifact("synthborn-terrascape", "Terrascape");

function artifact(repoName, jarBaseName) {
  return {
    projectDir: path.join(workspaceRoot, repoName),
    moduleName: jarBaseName,
    jarBaseName,
  };
}

module.exports = {
  repoRoot,
  defaultTarget: "default",
  targets: {
    default: {
      saveName: "overseer-test",
      bind: "0.0.0.0:5550",
      rconPort: 25577,
      minRamGB: 2,
      maxRamGB: 6,
      verifyPattern: "SynthOverseer setup complete",
      // rconPort below is the runtime control endpoint (stop/status/llm-health) served by the
      // already-deployed SynthRCON plugin. The synthborn-rcon repo is retired and no longer
      // built/shipped, so it is not listed as a build artifact here.
      artifacts: [overseer],
    },
    combined: {
      saveName: "synthborn-combined",
      bind: "0.0.0.0:5522",
      rconPort: 25579,
      terrascapeHttpPort: 5961,
      minRamGB: 3,
      maxRamGB: 8,
      verifyPattern: [
        "SynthUnits setup complete",
        "SynthOverseer setup complete",
        "Terrascape started",
      ],
      artifacts: [kyn, overseer, terrascape],
    },
  },
};
