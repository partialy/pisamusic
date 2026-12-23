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
    rollupOptions: {
      output: {
        manualChunks(id) {
          if (!id.includes("node_modules")) return undefined;
          if (/[\\/]node_modules[\\/](react|react-dom|react-router|react-router-dom|scheduler)[\\/]/.test(id)) {
            return "vendor-react";
          }
          if (/[\\/]node_modules[\\/](antd|@ant-design|rc-|@rc-component)[\\/]/.test(id)) {
            return "vendor-antd";
          }
          if (/[\\/]node_modules[\\/](recharts|d3-|victory-vendor)[\\/]/.test(id)) {
            return "vendor-charts";
          }
          if (/[\\/]node_modules[\\/](dayjs)[\\/]/.test(id)) {
            return "vendor-dayjs";
          }
          return undefined;
        },
      },
    },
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
