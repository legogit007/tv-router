// ESLint flat config (eslint.org/docs/latest/use/configure/configuration-files).
// Only the Send-from-phone page is JavaScript; Kotlin uses ktlint
// (android/.editorconfig) and Go uses golangci-lint (golib/.golangci.yml).
import js from '@eslint/js';
import { defineConfig, globalIgnores } from 'eslint/config';
import globals from 'globals';

export default defineConfig([
  globalIgnores(['**/node_modules/', 'android/', 'golib/phonesend/tweetnacl-*.min.js']),
  {
    files: ['golib/phonesend/page.js'],
    extends: [js.configs.recommended],
    languageOptions: {
      // page.js is ES5 on purpose so older phone browsers can still run it.
      ecmaVersion: 5,
      sourceType: 'script',
      // Syntax stays ES5, but the page feature-checks and then uses newer
      // built-ins (Uint8Array, Intl, fetch). nacl comes from the vendored
      // tweetnacl script loaded just before page.js.
      globals: { ...globals.builtin, ...globals.browser, nacl: 'readonly' },
    },
    rules: {
      // ES5 has no optional catch binding, so unused catch parameters stay.
      'no-unused-vars': ['error', { caughtErrors: 'none' }],
    },
    linterOptions: { reportUnusedDisableDirectives: 'error' },
  },
  {
    files: ['eslint.config.js'],
    extends: [js.configs.recommended],
    languageOptions: { globals: { ...globals.node } },
  },
]);
