import react from '@vitejs/plugin-react'
import { defineConfig } from 'vitest/config'

// In development the SPA and the backend must look like one origin (C §3: no CORS, session cookie + CSRF),
// so the dev server proxies API and sign-in routes to Spring Boot on :8080.
// FAS_BACKEND_URL lets a developer point the dev server at a backend on another port.
const env = (globalThis as { process?: { env: Record<string, string | undefined> } }).process?.env ?? {}
const backend = env.FAS_BACKEND_URL ?? 'http://localhost:8080'

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/api': backend,
      '/oauth2': backend,
      '/login': backend,
      '/dev-login': backend, // local demo sign-in (backend test sources only)
    },
  },
  build: {
    outDir: 'dist',
    sourcemap: false,
  },
  test: {
    environment: 'jsdom',
    include: ['src/**/*.test.{ts,tsx}'], // e2e/ holds the Playwright tests
    setupFiles: ['./src/test/setup.ts'],
  },
})
