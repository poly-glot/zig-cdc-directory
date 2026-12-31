import { readdirSync } from 'node:fs';

import js from '@eslint/js';

const MARKUP_SINK = '/^(innerHTML|insertAdjacentHTML|outerHTML|setHTMLUnsafe)$/';

const WITHOUT_PAGE = readdirSync(new URL('src/test/js/', import.meta.url)).map((name) => `**/js/${name.replace('.test.js', '.js')}`);

export default [
    js.configs.recommended,
    {
        languageOptions: {
            ecmaVersion: 2024,
            sourceType: 'module',
        },
        rules: {
            complexity: ['error', 6],
            'consistent-return': 'error',
            eqeqeq: ['error', 'always'],
            'no-console': ['warn', { allow: ['warn', 'error'] }],
            'no-param-reassign': 'error',
            'no-restricted-syntax': [
                'error',
                {
                    message: 'Turn markup into nodes with markup() in dom.js.',
                    selector: `MemberExpression:matches([property.name=${MARKUP_SINK}], [property.value=${MARKUP_SINK}]):not(FunctionDeclaration[id.name="markup"] *)`,
                },
            ],
            'no-shadow': 'error',
            'no-var': 'error',
            'prefer-const': 'error',
            'require-await': 'error',
        },
    },
    {
        files: ['src/main/resources/static/js/*.js'],
        ignores: WITHOUT_PAGE,
        rules: { 'no-undef': 'off' },
    },
    {
        files: [...WITHOUT_PAGE, 'src/test/js/*.js'],
        languageOptions: { globals: { Response: 'readonly', URL: 'readonly', fetch: 'readonly', setTimeout: 'readonly' } },
    },
];
