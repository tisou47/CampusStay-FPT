import { fileURLToPath, URL } from 'node:url'
import { defineConfig, loadEnv } from 'vite'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'

// The 3D map's libraries and their own dependencies.
const THREE_STACK =
  /node_modules[\\/](three|three-stdlib|three-mesh-bvh|@react-three|camera-controls|troika-[^\\/]+|maath|meshline|stats-gl|stats\.js|detect-gpu|hls\.js|@mediapipe|@monogrid|@use-gesture|tunnel-rat|its-fine|react-use-measure|suspend-react|glsl-noise|bidi-js|webgl-sdf-generator|postprocessing|n8ao)[\\/]/

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), 'VITE_')
  return {
    plugins: [react(), tailwindcss()],
    resolve: {
      alias: {
        '@': fileURLToPath(new URL('./src', import.meta.url)),
      },
    },
    server: {
      // In development the app calls /api on the Vite server, which forwards to the backend.
      proxy: {
        '/api': {
          target: env.VITE_API_PROXY_TARGET || 'http://localhost:8080',
          changeOrigin: true,
          // Browsers send "Origin: http://localhost:5173" with every POST. After changeOrigin the API would see a
          // cross-origin call and its CORS check (closed unless CORS_ALLOWED_ORIGINS is set) answers 403.
          // Through this proxy the call is same-origin, so the header is dropped.
          configure: (proxy) => proxy.on('proxyReq', (proxyReq) => proxyReq.removeHeader('origin')),
        },
      },
    },
    build: {
      rolldownOptions: {
        output: {
          // Libraries in one long-cached chunk; each page is its own chunk, loaded on its first visit (app/router.jsx).
          // jsQR stays out of it: only the visitor desk's camera loads it, on demand. So does the 3D stack (three,
          // react-three-fiber, drei and what they bring): only Student › Campus map loads it, in its own chunk.
          codeSplitting: {
            groups: [{ name: 'vendor', test: (id) => /node_modules[\\/](?!jsqr[\\/])/.test(id) && !THREE_STACK.test(id) }],
          },
        },
      },
    },
  }
})
