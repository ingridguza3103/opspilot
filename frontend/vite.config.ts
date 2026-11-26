import react from '@vitejs/plugin-react'
import { defineConfig } from 'vitest/config'

export default defineConfig({
  plugins: [react()],

  test: {
    environment: 'jsdom',

    setupFiles: ['./src/test/setup.ts'],

    include: [
      'src/**/*.test.ts',
      'src/**/*.test.tsx',
    ],

    coverage: {
      provider: 'v8',

      reporter: [
        'text',
        'html',
        'lcov',
        'json-summary',
      ],

      reportsDirectory: './coverage',

      include: [
        'src/**/*.{ts,tsx}',
      ],

      exclude: [
        'src/**/*.test.*',
        'src/**/*.spec.*',
        'src/test/**',
        'src/**/*.d.ts',
        'src/main.tsx',
      ],

      thresholds: {
        lines: 80,
        functions: 80,
        branches: 80,
        statements: 80,
      },
    },
  },
})
