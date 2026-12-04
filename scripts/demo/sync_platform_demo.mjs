#!/usr/bin/env node
// Copies the platform's demo dataset into this repository (docs/PROMPT.md 0.1.3; the platform's
// DEMO-LIVE-3 design, "The dataset for the mobile app").
//
// Reads lib/demo/schools.ts and lib/demo/dataset.ts from a read-only checkout of the platform
// repository, runs buildDemoDataset(school, anchor) for the three schools with Node's type
// stripping, and writes the answers unchanged to shared/demo/platform/<school>.json. Nothing in
// the platform repository is written. scripts/demo/build_demo_dataset.py then builds the app's
// demo file from these copies.
//
// Sync only from reviewed commits on the platform's main branch (until DEMO-LIVE-3 merges, from its
// PR head, recorded in SOURCE.txt).
//
// Usage: node scripts/demo/sync_platform_demo.mjs <platform-checkout> [anchor YYYY-MM-DD] [source label]
import { execFileSync } from "node:child_process";
import { mkdtempSync, readFileSync, writeFileSync, mkdirSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, resolve, dirname } from "node:path";
import { fileURLToPath } from "node:url";

const [platform, anchor = "2026-12-07", source = "platform main"] = process.argv.slice(2);
if (!platform) { console.error("usage: sync_platform_demo.mjs <platform-checkout> [anchor] [source]"); process.exit(2); }
if (!/^\d{4}-\d{2}-\d{2}$/.test(anchor)) { console.error("anchor must be YYYY-MM-DD"); process.exit(2); }

const root = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const work = mkdtempSync(join(tmpdir(), "demo-sync-"));
try {
  const schools = readFileSync(join(platform, "lib/demo/schools.ts"), "utf8");
  const dataset = readFileSync(join(platform, "lib/demo/dataset.ts"), "utf8")
    .replace(/from "@\/lib\/demo\/schools"/g, 'from "./schools.ts"');
  writeFileSync(join(work, "schools.ts"), schools);
  writeFileSync(join(work, "dataset.ts"), dataset);
  const runner = `import { buildDemoDataset } from "./dataset.ts";
for (const key of ["river", "lycee", "arabic"]) process.stdout.write(JSON.stringify(buildDemoDataset(key, ${JSON.stringify(anchor)})) + "\\n");`;
  writeFileSync(join(work, "run.mts"), runner);
  // The platform's code runs sandboxed: read access to the temporary folder only, no writes, no child processes.
  const out = execFileSync(process.execPath, [
    "--experimental-permission", `--allow-fs-read=${work}`, "--experimental-strip-types", "--no-warnings", join(work, "run.mts"),
  ], { encoding: "utf8" });
  const dir = join(root, "shared/demo/platform");
  mkdirSync(dir, { recursive: true });
  for (const line of out.trim().split("\n")) {
    const data = JSON.parse(line);
    if (!["river", "lycee", "arabic"].includes(data?.school?.key)) throw new Error("unexpected school key in the dataset");
    writeFileSync(join(dir, `${data.school.key}.json`), JSON.stringify(data, null, 1) + "\n");
  }
  writeFileSync(join(dir, "SOURCE.txt"), `Copied from the platform repository's lib/demo (${source}), anchor day ${anchor}.\nDo not edit by hand; run scripts/demo/sync_platform_demo.mjs.\n`);
  console.log(`synced three schools, anchor ${anchor}`);
} finally {
  rmSync(work, { recursive: true, force: true });
}
