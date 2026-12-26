import { execFileSync } from "node:child_process";
import { existsSync, readFileSync } from "node:fs";
import { posix as path } from "node:path";
import { fileURLToPath } from "node:url";

const root = fileURLToPath(new URL("../", import.meta.url));
const git = (...args) => execFileSync("git", args, { cwd: root, encoding: "utf8" }).split("\0").filter(Boolean);
const tracked = new Set(git("ls-files", "-z", "--cached"));
const untracked = git("ls-files", "-z", "--others", "--exclude-standard");
const files = new Set([...tracked, ...untracked].filter(file => existsSync(root + file)));
const read = file => readFileSync(root + file, "utf8");
const errors = [];

function requireFile(file, label) {
  if (files.has(file)) return true;
  errors.push(label + " 缺少源码、未纳入 Git 或已被忽略 " + file);
  return false;
}

function verifyTestEntries() {
  const modules = ["server", "server/admin", "server/app-h5", "yixi"];
  let commands = 0;
  for (const module of modules) {
    const scripts = JSON.parse(read(module + "/package.json")).scripts;
    for (const [name, command] of Object.entries(scripts)) {
      if (!/^(test|verify|check)(:|$)/.test(name)) continue;
      commands++;
      const label = module + " " + name;
      const vitestConfig = command.match(/\bvitest run --config ([\w./-]+)/)?.[1];
      if (vitestConfig) {
        const config = module + "/" + vitestConfig;
        if (!requireFile(config, label)) continue;
        const includes = read(config).match(/\binclude\s*:\s*\[([^\]]+)]/s)?.[1] ?? "";
        const globs = [...includes.matchAll(/["']([^"']+)["']/g)].map(match => module + "/" + match[1]);
        for (const glob of globs) {
          if (!/[?*{}\[\]]/.test(glob)) requireFile(glob, label);
        }
        if (!globs.some(glob => [...files].some(file => path.matchesGlob(file, glob)))) {
          errors.push(label + " 未匹配任何可入库的测试 " + config);
        }
        continue;
      }
      const targets = [...command.matchAll(/(?:^|\s)((?:\.\.\/|[\w-]+\/)[\w./-]+\.(?:[cm]?js|[cm]?ts))(?=\s|$)/g)]
        .map(match => match[1]);
      if (!targets.length) {
        const alias = command.match(/^pnpm (?:run )?(test(?::[\w:-]+)?)$/)?.[1];
        if (alias && alias !== name && scripts[alias]) continue;
        errors.push(label + " 无可检查的执行入口");
        continue;
      }
      for (const target of targets) {
        const source = module === "server" && target.startsWith("dist/")
          ? target.replace(/^dist\/(.*)\.js$/, "src/$1.ts")
          : target;
        requireFile(path.normalize(path.join(module, source)), label);
      }
    }
  }
  console.log("已检查 " + commands + " 个测试与校验命令");
}

function headingAnchor(text) {
  return text.toLowerCase().trim().replace(/[\p{P}\p{S}]/gu, character => /[-_]/.test(character) ? character : "")
    .replace(/ /g, "-");
}

function verifyRuleLinks() {
  const entries = /^(?:AGENTS\.md|(?:pm|yixi|server(?:\/(?:admin|app-h5))?)\/AGENTS\.md|(?:agents|pm\/agents|yixi\/agents|server\/(?:admin\/)?agents)\/[^/]+\.md)$/;
  const docs = [...files].filter(file => entries.test(file) && !/^(?:RULE_AUDIT_|CLIENT_REQUEST_CACHE_V1)/.test(path.basename(file)) && !file.includes("_PLAN"));
  let count = 0;
  for (const doc of docs) {
    for (const [, link] of read(doc).matchAll(/\]\(([^)\r\n]+)\)/g)) {
      if (/^[a-z]+:/i.test(link) || link.startsWith("/")) continue;
      const [relative, anchor] = link.split("#");
      const dest = relative ? path.normalize(path.join(path.dirname(doc), decodeURI(relative).replace(/\/$/, ""))) : doc;
      const directory = [...files].some(file => file.startsWith(dest + "/"));
      if (!files.has(dest) && !directory) {
        errors.push(doc + " 的链接不存在于版本文件 " + link);
      } else if (anchor && dest.endsWith(".md") && files.has(dest)) {
        const headings = [...read(dest).matchAll(/^#{1,6} (.+)$/gm)].map(match => headingAnchor(match[1]));
        if (!headings.includes(decodeURIComponent(anchor))) errors.push(doc + " 的标题链接无匹配 " + link);
      }
      count++;
    }
  }
  console.log("已检查 " + docs.length + " 份规则文档的 " + count + " 个链接");
}

function verifyNewAssets() {
  const added = new Set([...untracked, ...git("diff", "HEAD", "--name-only", "--diff-filter=A", "-z")]);
  const protectedAsset = /(^|\/)(?:\.env|[^/]+\.(?:jks|keystore|sqlite3?|db|log))$|^(?:server\/(?:uploads|data|web-admin|web-h5)|yixi\/(?:dist|out))\//i;
  for (const file of added) {
    if (protectedAsset.test(file)) errors.push("新增运行或敏感资产 " + file);
  }
}

function verifyReleaseInputs() {
  const source = "server/package.json";
  const { scripts } = JSON.parse(read(source));
  for (const command of ["build:prod", "--dir admin build", "--dir app-h5 build"]) {
    if (!scripts["build:release"].includes(command)) errors.push(source + " 的发布构建缺少 " + command);
  }
  const prod = JSON.parse(read("server/tsconfig.build.json"));
  for (const suffix of ["spec", "case", "test"]) {
    if (!prod.exclude.some(pattern => pattern.endsWith("*." + suffix + ".ts"))) {
      errors.push("生产 TypeScript 构建未排除 " + suffix + " 用例");
    }
  }
  const required = ["dist", "web-admin", "web-h5", "frontend-html", "package.json", "pnpm-lock.yaml"];
  const allowed = new Set([...required, "static", "discover", ".env.example"]);
  for (const workflow of [".github/workflows/deploy-server.yml", ".workflow/deploy-server.yml"]) {
    const copies = new Set([...read(workflow).matchAll(/\bcp\s+(?:-[a-z]+\s+)?((?:server\/\S+\s+)+)\/tmp\/release-pkg/g)]
      .flatMap(match => match[1].trim().split(/\s+/).map(file => file.slice("server/".length))));
    for (const file of required) {
      if (!copies.has(file)) errors.push(workflow + " 发布包缺少 " + file);
    }
    for (const file of copies) {
      if (!allowed.has(file)) errors.push(workflow + " 发布包包含未登记的输入 " + file);
    }
  }
}

verifyTestEntries();
verifyNewAssets();
if (!process.argv.includes("--entries-only")) {
  verifyRuleLinks();
  verifyReleaseInputs();
}
for (const protocol of ["pm-action", "pm-doc"]) {
  execFileSync(process.execPath, ["shared/" + protocol + "/generate.mjs", "--check"], { cwd: root, stdio: "inherit" });
}
if (errors.length) {
  console.error(errors.join("\n"));
  process.exitCode = 1;
}
