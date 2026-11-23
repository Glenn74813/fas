import { defineConfig, devices } from '@playwright/test'

// End-to-end tests (J §3) against the whole application on one origin: the production build of the SPA served by the
// Spring Boot backend (profile `spa`), with the local portal's synthetic demo data in a throw-away SQL Server
// container and its demo sign-in standing in for Entra ID. Nothing here touches a shared environment.
//
//   npm run e2e                       runs against the local portal on :8181, starting it first (about two minutes)
//                                     when it is not up; the tests add their synthetic records to its demo data
//   FAS_E2E_URL=http://host:port npm run e2e   runs against another portal that is already up
const external = process.env.FAS_E2E_URL
const port = 8181 // the one local portal; :8080 and :5173 belong to other projects on the build machine

export default defineConfig({
  testDir: './e2e',
  fullyParallel: false, // the tests share one demo database
  workers: 1,
  retries: 0,
  timeout: 60_000,
  expect: { timeout: 15_000 },
  reporter: [['list'], ['html', { open: 'never', outputFolder: 'playwright-report' }]],
  use: {
    baseURL: external ?? `http://localhost:${port}`,
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
  webServer: external ? undefined : {
    command: `bash -c "source ../.tools/env.sh && npm run build && cd ../backend && ./mvnw -o -q -Pspa spring-boot:test-run `
      + `-Dspring-boot.run.main-class=localportal.LocalPortal -Dspring-boot.run.arguments=--server.port=${port}"`,
    // readiness, not liveness: the portal accepts traffic only once its demo data is loaded
    url: `http://localhost:${port}/actuator/health/readiness`,
    timeout: 360_000,
    reuseExistingServer: true,
    stdout: 'ignore',
    stderr: 'pipe',
  },
})
