import { clearSync, paintProof, refreshProof } from './shell.js';

const POLL_MS = 1000;

const toolbar = document.querySelector('.toolbar');
const part = (selector) => toolbar.querySelector(selector);

const stripAnswer = document.querySelector('.strip__answer');
const progress = part('.toolbar__progress');

let rebuildTimer;

function renderToolbar({ isRebuilding, isChange, hasSpread }) {
    part('.toolbar__outcome').hidden = false;
    part('.toolbar__rebuild').hidden = !isRebuilding;
    part('.timeline').hidden = !isChange;
    part('.proof').hidden = isRebuilding;
    part('.proof__group--events').hidden = !isChange;
    part('.toolbar__see').hidden = !isChange;
    part('.spread').hidden = !hasSpread;
}

export function announce(text) {
    part('.toolbar__outcome').hidden = false;
    part('.toolbar__sentence').textContent = text;
    stripAnswer.textContent = text;
}

function showEvents(list) {
    const lines = (list.length ? list : ['–']).map((event) => {
        const line = document.createElement('code');
        line.className = 'proof__event';
        line.textContent = event;

        return line;
    });

    part('.proof__events').replaceChildren(...lines);
}

function showStages(outcome) {
    for (const time of toolbar.querySelectorAll('[data-stage]')) {
        time.textContent = outcome[time.dataset.stage];
    }

    const percent = outcome.acknowledgedPercent;
    part('.timeline__stage--acknowledged').style.left = percent === null ? '' : `${percent}%`;
}

export function showSaving() {
    for (const selector of ['.timeline', '.proof', '.proof__group--events', '.spread', '.toolbar__see', '.toolbar__rebuild']) {
        part(selector).hidden = true;
    }

    clearSync();
    announce('Saving');
}

export function showChange(outcome) {
    renderToolbar({ isRebuilding: false, isChange: true, hasSpread: outcome.spread });
    showStages(outcome);
    showEvents(outcome.events);
    paintProof(outcome.proof);
    part('.toolbar__see').href = outcome.select === null ? '/' : `/category/${outcome.select}`;
    announce(outcome.sentence);
    refreshProof();
}

function showProgress({ rowsDone, rowsTotal, progress: text }) {
    if (rowsTotal === null) {
        progress.removeAttribute('value');
    } else {
        progress.max = rowsTotal;
        progress.value = rowsDone;
    }

    part('.toolbar__count').textContent = text;
}

export function stopRebuild() {
    clearTimeout(rebuildTimer);
}

export function showRebuild(status) {
    stopRebuild();

    const isRunning = status.state === 'running';

    renderToolbar({ isRebuilding: isRunning, isChange: false, hasSpread: false });
    announce(status.sentence);
    paintProof(status.proof);

    if (status.state === 'done') {
        refreshProof();
    }

    if (isRunning) {
        showProgress(status);
    }

    if (isRunning || status.state === 'failed') {
        rebuildTimer = setTimeout(pollRebuild, POLL_MS);
    }
}

async function pollRebuild() {
    const response = await fetch('/admin/rebuild');

    if (response.ok) {
        showRebuild(await response.json());
        return;
    }

    rebuildTimer = setTimeout(pollRebuild, POLL_MS);
}
