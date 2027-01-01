import { parts } from './dom.js';
import './toolbar.js';

for (const button of parts(document, '.switch__option[value="mysql"], .switch__option[value="elasticsearch"]')) {
    button.addEventListener('click', () => {
        document.cookie = `__session=${button.getAttribute('value')}; max-age=31536000; path=/; samesite=lax`;
        location.reload();
    });
}

document.addEventListener(
    'toggle',
    ({ target }) => {
        if (target instanceof Element && target.matches('.more:not([open])')) {
            target.scrollIntoView({ block: 'center' });
        }
    },
    true,
);
