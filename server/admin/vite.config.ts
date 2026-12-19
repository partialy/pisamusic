import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

export default defineConfig({
  base: "/partialy/",
  plugins: [
    react(),
    {
      name: "root-icon-href",
      transformIndexHtml: {
        order: "post",
        handler(html) {
          return html.replace(/(href=")\/partialy(\/pisamusic_icon_1024\.png")/g, "$1$2");
        },
      },
    },
  ],
  build: {
    outDir: "../web-admin",
    emptyOutDir: true,
  },
  server: {
    port: 5173,
    fs: {
      allow: [".."],
    },
    proxy: {
      "/api": {
        target: "http://localhost:53380",
        changeOrigin: true,
      },
      "/h5": {
        target: "http://localhost:5174",
        changeOrigin: true,
      },
      "/static": {
        target: "http://localhost:53380",
        changeOrigin: true,
      },
      "/uploads": {
        target: "http://localhost:53380",
        changeOrigin: true,
      },
      "/socket.io": {
        target: "http://localhost:53380",
        changeOrigin: true,
        ws: true,
      },
    },
  },
});
