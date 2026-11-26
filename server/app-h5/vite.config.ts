import { defineConfig, type Plugin } from "vite";
import react from "@vitejs/plugin-react";
import tailwindcss from "@tailwindcss/vite";
import { buildH5ManifestDocument } from "./src/pages/manifest";

function h5PagesManifestPlugin(): Plugin {
  return {
    name: "pisa-h5-pages-manifest",
    configureServer(server) {
      server.middlewares.use(async (req, res, next) => {
        const cleanUrl = (req.url ?? "").split("?")[0];
        if (cleanUrl !== "/h5/pages-manifest.json" && cleanUrl !== "/pages-manifest.json") {
          next();
          return;
        }
        try {
          const mod = await server.ssrLoadModule("/src/pages/manifest.ts");
          const doc = typeof mod.buildH5ManifestDocument === "function"
            ? mod.buildH5ManifestDocument()
            : buildH5ManifestDocument();
          res.statusCode = 200;
          res.setHeader("Content-Type", "application/json; charset=utf-8");
          res.setHeader("Cache-Control", "no-store");
          res.end(JSON.stringify(doc, null, 2));
        } catch {
          next();
        }
      });
    },
    generateBundle() {
      this.emitFile({
        type: "asset",
        fileName: "pages-manifest.json",
        source: JSON.stringify(buildH5ManifestDocument(), null, 2),
      });
    },
  };
}

export default defineConfig({
  base: "/h5/",
  plugins: [react(), tailwindcss(), h5PagesManifestPlugin()],
  build: {
    outDir: "../web-h5",
    emptyOutDir: true,
  },
  server: {
    port: 5174,
    proxy: {
      "/api": {
        target: "http://localhost:53380",
        changeOrigin: true,
      },
    },
  },
});
