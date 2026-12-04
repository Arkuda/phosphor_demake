import { build } from "esbuild";
import { copyFile, mkdir, readFile, writeFile } from "node:fs/promises";
import path from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const root = fileURLToPath(new URL("../", import.meta.url));
// npm's release lags the site. Its lockfile pins the source archive and integrity.
const packageRoot = path.join(root, "node_modules", "ascii.rest");
const { version } = JSON.parse(await readFile(path.join(packageRoot, "package.json"), "utf8"));
const manifest = JSON.parse(await readFile(path.join(root, "package.json"), "utf8"));
const revision = new URL(manifest.devDependencies["ascii.rest"]).pathname.split("/").at(-1);
const source = `${version} (${revision.slice(0, 7)})`;
const pieceDir = path.join(packageRoot, "src", "pieces");

// Keep composed scenes, not the upstream gallery's logos, UI demos and shapes.
const sceneIds = [
  "alpine-dawn", "amer-fort", "aurora-fjord", "black-prism", "cloud-sea",
  "deep-reef", "desert-night", "earthrise", "gangaur-ghat", "jal-mahal",
  "jungle-falls", "kite-festival", "kyoto-dusk", "lake-pichola", "lantern-lake",
  "marine-drive", "misty-forest", "night-coast", "night-highway", "ocean-sunset",
  "prism-city", "saturn-rise", "snow-train", "storm-plains", "taj-dawn",
  "tokyo-rain", "varanasi-ghats", "volcano-night",
];
const imports = sceneIds.map((id, index) =>
  `import * as p${index} from ${JSON.stringify(path.join(pieceDir, `${id}.ts`))};`
);
const entries = sceneIds.map((id, index) => `[${JSON.stringify(id)}]:p${index}`);
const contents = `${imports.join("\n")}\nexport const catalogue = Object.freeze({${entries.join(",")}});`;
// Node does not strip types in dependencies; bundle the same sources for metadata.
const metadata = await build({
  stdin: { contents, resolveDir: root },
  bundle: true, write: false, format: "esm", platform: "node",
});
const { catalogue } = await import(`data:text/javascript;base64,${Buffer.from(metadata.outputFiles[0].contents).toString("base64")}`);
const pieces = [];
for (const id of sceneIds) {
  const piece = catalogue[id];
  const { name, category, note, cols, rows, fps } = piece.meta;
  if (typeof piece.default !== "function" || typeof name !== "string" || category !== "scenes" ||
      typeof note !== "string" || !Number.isInteger(cols) || cols <= 0 || !Number.isInteger(rows) || rows <= 0 ||
      !Number.isFinite(fps) || fps < 0) throw new Error(`Invalid upstream scene metadata: ${id}`);
  pieces.push({ id, name, category, note, cols, rows, fps });
}
const outputDir = path.join(root, "app", "src", "main", "assets", "ascii");
await mkdir(outputDir, { recursive: true });
await build({
  absWorkingDir: root,
  entryPoints: ["scripts/ascii-player.ts"],
  outfile: path.join(outputDir, "player.js"),
  bundle: true,
  format: "iife",
  platform: "browser",
  target: "chrome100",
  minify: true,
  legalComments: "inline",
  charset: "utf8",
  banner: { js: `/*! ascii.rest ${source} by bas3line (https://github.com/bas3line), MIT. See LICENSE. */` },
  plugins: [{
    name: "pinned-ascii-catalogue",
    setup(builder) {
      builder.onResolve({ filter: /^phosphor:catalog$/ }, () => ({ path: "catalog", namespace: "phosphor" }));
      builder.onLoad({ filter: /.*/, namespace: "phosphor" }, () => ({
        loader: "js",
        resolveDir: root,
        contents,
      }));
      builder.onResolve({ filter: /^phosphor:mount$/ }, () => ({ path: path.join(packageRoot, "src", "mount.ts") }));
    },
  }],
});
await writeFile(path.join(outputDir, "catalog.json"), JSON.stringify({ version, revision, pieces }, null, 2) + "\n");
await copyFile(path.join(packageRoot, "LICENSE"), path.join(outputDir, "LICENSE"));
await writeFile(path.join(outputDir, "index.html"), `<!doctype html>
<!-- ascii.rest ${source}, copyright 2026 bas3line; MIT license in LICENSE. -->
<html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self'; style-src 'unsafe-inline'; connect-src 'none'; img-src 'none'; font-src 'none'; media-src 'none'; frame-src 'none'; worker-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none'">
<title>Phosphor offline ASCII art — ascii.rest</title>
<style>html,body{margin:0;width:100%;height:100%;overflow:hidden}body{display:flex;align-items:center;justify-content:center;background:#080b12;pointer-events:none;user-select:none}canvas{display:block;flex:none}#error{display:none;position:absolute;inset:0;margin:0;padding:12px;box-sizing:border-box;white-space:pre-wrap;font:14px monospace}</style>
</head><body><canvas id="art" aria-hidden="true"></canvas><pre id="error"></pre><script src="player.js"></script></body></html>
`);
console.log(`Bundled ${pieces.length} curated ascii.rest scenes (${revision.slice(0, 7)}) into ${path.relative(root, outputDir)}`);
