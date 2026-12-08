import { build } from "esbuild";
import { existsSync, mkdirSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const scriptDir = dirname(fileURLToPath(import.meta.url));
const repoRoot = resolve(scriptDir, "../..");
const gameEntry = resolve(
    repoRoot,
    "components/neterror/resources/dino_game/offline.ts"
);
const appDir = resolve(repoRoot, "dinochromiums");
const assetDir = resolve(
    appDir,
    "app/src/main/assets/chromium_dino"
);
const outputFile = resolve(assetDir, "chromium-dino.js");

if (!existsSync(gameEntry)) {
    throw new Error(
        "Chromium Dino TypeScript source is missing: " + gameEntry
    );
}

const assertShim = resolve(appDir, "shims/assert.ts");
const loadTimeDataShim = resolve(appDir, "shims/load_time_data.ts");
mkdirSync(assetDir, { recursive: true });

await build({
    entryPoints: [gameEntry],
    outfile: outputFile,
    bundle: true,
    platform: "browser",
    format: "iife",
    globalName: "ChromiumDino",
    target: ["es2020"],
    minify: true,
    legalComments: "inline",
    sourcemap: false,
    plugins: [{
        name: "chromium-resource-compat",
        setup(builder) {
            builder.onResolve(
                { filter: /^chrome:\/\/resources\/js\/assert\.js$/ },
                () => ({ path: assertShim })
            );
            builder.onResolve(
                { filter: /^chrome:\/\/resources\/js\/load_time_data\.js$/ },
                () => ({ path: loadTimeDataShim })
            );
            // Chromium TypeScript imports use ".js" specifiers while the
            // checked-in source files are ".ts". Resolve the source files
            // without changing Chromium's upstream files.
            builder.onResolve({ filter: /\.js$/ }, (args) => {
                if (!args.path.startsWith("./") &&
                        !args.path.startsWith("../")) {
                    return null;
                }
                const jsPath = resolve(args.resolveDir, args.path);
                if (existsSync(jsPath)) return null;
                const tsPath = jsPath.replace(/\.js$/, ".ts");
                return existsSync(tsPath) ? { path: tsPath } : null;
            });
        }
    }]
});

console.log("Bundled original Chromium T-Rex Runner for standalone V8: " + outputFile);
