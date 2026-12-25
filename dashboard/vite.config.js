// Builds both pages into server/public, which the Node server and Cloudflare serve as they are.
import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

const server = process.env.KAVACH_SERVER || 'http://localhost:3000';

export default defineConfig({
  plugins: [react()],
  server: { proxy: { '/api': server, '/live': { target: server, ws: true } } },
  build: {
    outDir: '../server/public',
    emptyOutDir: true,
    chunkSizeWarningLimit: 900,
    rollupOptions: {
      input: { index: 'index.html', family: 'family.html' },
      // Fixed names keep the committed build small to review; the server revalidates them by ETag.
      output: { entryFileNames: '[name].js', chunkFileNames: '[name].js', assetFileNames: '[name][extname]' },
    },
  },
});
