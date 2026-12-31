import { part, parts } from './dom.js';
import { NOTHING_SHOWN, failed, hiddenParts, progressOf, rebuilding, saved, saving, sentenceOf } from './outcome.js';
import { followRebuild } from './rebuild.js';
import { UNMEASURED, syncSentence } from './rules.js';
import { latest, readJson } from './server.js';

const toolbar = part(document, '.toolbar');
const details = part(document, '.strip__details');
const stripAnswer = part(document, '.strip__answer');
const syncFact = part(document, '[data-sync]');
const connectorFact = part(document, '[data-connector]');
const firstAnswer = stripAnswer.textContent;

const readProof = latest(readJson);

let state = NOTHING_SHOWN;
let opener = details;

function write(element, text) {
    if (element.textContent !== text) {
        element.textContent = text;
    }
}

function writeAll(selector, textOf) {
    for (const element of parts(toolbar, selector)) {
        write(element, textOf(element.dataset));
    }
}

function renderProof({ proof }) {
    writeAll('[data-proof]', ({ proof: name = '' }) => proof[name]);
    write(syncFact, syncSentence(proof.inSync, syncFact.dataset.other));
    write(connectorFact, `Connector ${proof.memory}`);
}

function eventLine(event) {
    const line = document.createElement('code');
    line.className = 'proof__event';
    line.textContent = event;

    return line;
}

function renderChange({ acknowledgedPercent, events, select, ...stages }) {
    const lines = events.length ? events : ['–'];

    writeAll('[data-stage]', ({ stage = '' }) => stages[stage]);
    part(toolbar, '.timeline__stage--acknowledged').style.left = acknowledgedPercent === null ? '' : `${acknowledgedPercent}%`;
    part(toolbar, '.toolbar__see').setAttribute('href', select === null ? '/' : `/category/${select}`);
    part(toolbar, '.proof__events').replaceChildren(...lines.map(eventLine));
}

function renderProgress({ rowsDone, rowsTotal }) {
    const progress = part(toolbar, '.toolbar__progress');

    if (rowsTotal === null) {
        progress.removeAttribute('value');
        return;
    }

    progress.setAttribute('max', rowsTotal);
    progress.setAttribute('value', rowsDone);
}

function renderParts() {
    for (const [selector, isHidden] of Object.entries(hiddenParts(state))) {
        for (const element of parts(document, selector)) {
            element.hidden = isHidden;
        }
    }
}

function render() {
    const sentence = sentenceOf(state);

    renderParts();
    details.setAttribute('aria-expanded', String(state.isOpen));
    writeAll('.toolbar__sentence', () => sentence);
    writeAll('.toolbar__count', () => progressOf(state));
    write(stripAnswer, sentence || firstAnswer);
    renderProof(state);

    if (state.rebuild) {
        renderProgress(state.rebuild);
    }
}

function update(changes) {
    state = { ...state, ...changes };
    render();
}

async function refreshProof() {
    const answer = await readProof('/proof');

    if (answer && !state.isSaving) {
        update({ proof: answer.body ?? UNMEASURED });
    }
}

export function openToolbar(from) {
    opener = from;
    update({ isOpen: true });

    toolbar.focus({ preventScroll: true });
    toolbar.scrollIntoView({ block: 'nearest' });
}

function closeToolbar() {
    update({ isOpen: false });

    (opener.checkVisibility() ? opener : details).focus();
}

export const showSaving = () => update(saving(state));

export function showChange(outcome) {
    update(saved(outcome));
    renderChange(outcome);
    refreshProof();
}

export function showFailure(message) {
    update(failed(message));
    refreshProof();
}

export const showNotice = (notice) => update({ notice });

function showProgress(rebuild) {
    update({ rebuild });

    if (rebuild.indexUsable) {
        refreshProof();
    }
}

export function showRebuild(rebuild) {
    update(rebuilding(rebuild));
    refreshProof();
    followRebuild(rebuild, showProgress);
}

details.addEventListener('click', () => {
    if (!state.isOpen) {
        openToolbar(details);
        refreshProof();
        return;
    }

    opener = details;
    closeToolbar();
});

part(toolbar, '.toolbar__close').addEventListener('click', closeToolbar);

toolbar.addEventListener('keydown', ({ key }) => {
    if (key === 'Escape') {
        closeToolbar();
    }
});

refreshProof();
