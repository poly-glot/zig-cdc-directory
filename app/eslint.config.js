import js from '@eslint/js';

export default [
    js.configs.recommended,
    {
        languageOptions: {
            ecmaVersion: 2024,
            globals: {
                FormData: 'readonly',
                ResizeObserver: 'readonly',
                URL: 'readonly',
                clearTimeout: 'readonly',
                document: 'readonly',
                fetch: 'readonly',
                history: 'readonly',
                location: 'readonly',
                setTimeout: 'readonly',
            },
            sourceType: 'module',
        },
        rules: {
            eqeqeq: ['error', 'always'],
            'no-console': ['warn', { allow: ['warn', 'error'] }],
            'no-unused-vars': ['warn', { argsIgnorePattern: '^_' }],
            'no-var': 'error',
            'prefer-const': 'error',
        },
    },
];
