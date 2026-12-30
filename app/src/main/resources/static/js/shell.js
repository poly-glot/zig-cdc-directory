const toolbar = document.querySelector('.toolbar');
const details = document.querySelector('.strip__details');
const syncFact = document.querySelector('[data-sync]');
const connectorFact = document.querySelector('[data-connector]');

let opener = details;
let proofRequest = 0;

function syncSentence(inSync) {
    const { other } = syncFact.dataset;
    const withOther = other ? ` with ${other}` : '';

    if (inSync === null) {
        return `Sync${withOther}: –`;
    }

    return inSync ? `In sync${withOther}` : `Not in sync${withOther}`;
}

export function paintProof(proof) {
    for (const figure of toolbar.querySelectorAll('[data-proof]')) {
        figure.textContent = proof[figure.dataset.proof];
    }

    syncFact.textContent = syncSentence(proof.inSync);
    connectorFact.textContent = `Connector ${proof.memory}`;
}

export function clearSync() {
    proofRequest++;
    syncFact.textContent = syncSentence(null);
}

export async function refreshProof() {
    const mine = ++proofRequest;
    const response = await fetch('/proof');
    const proof = response.ok && (await response.json());

    if (proof && mine === proofRequest) {
        paintProof(proof);
    }
}

export function openToolbar(from) {
    opener = from;
    toolbar.hidden = false;
    toolbar.querySelector('.proof').hidden = false;
    details.setAttribute('aria-expanded', 'true');

    toolbar.focus({ preventScroll: true });
    toolbar.scrollIntoView({ block: 'nearest' });
}

function closeToolbar() {
    toolbar.hidden = true;
    details.setAttribute('aria-expanded', 'false');

    const canReturn = opener.isConnected && !opener.disabled;
    (canReturn ? opener : details).focus();
}

for (const button of document.querySelectorAll('.switch__option[value="mysql"], .switch__option[value="elasticsearch"]')) {
    button.addEventListener('click', () => {
        document.cookie = `store=${button.value}; max-age=31536000; path=/; samesite=lax`;
        location.reload();
    });
}

details.addEventListener('click', () => {
    if (toolbar.hidden) {
        openToolbar(details);
        refreshProof();
        return;
    }

    opener = details;
    closeToolbar();
});

toolbar.querySelector('.toolbar__close').addEventListener('click', closeToolbar);

document.addEventListener('keydown', (event) => {
    if (event.key !== 'Escape' || toolbar.hidden || document.querySelector('dialog[open]')) {
        return;
    }

    closeToolbar();
});

refreshProof();

document.addEventListener(
    'toggle',
    ({ target }) => {
        if (target.matches('.more:not([open])')) {
            target.scrollIntoView({ block: 'center' });
        }
    },
    true,
);
