import { UNMEASURED } from './rules.js';

export const NOTHING_SHOWN = {
    change: null,
    isOpen: false,
    isSaving: false,
    message: null,
    notice: null,
    proof: UNMEASURED,
    rebuild: null,
};

const isRunning = (rebuild) => rebuild?.state === 'running';

export const saving = ({ proof, rebuild }) => ({
    change: null,
    isSaving: true,
    message: 'Saving',
    proof: { ...proof, inSync: null },
    rebuild: isRunning(rebuild) ? rebuild : null,
});

export const saved = (outcome) => ({ change: outcome, isSaving: false, message: outcome.sentence, proof: outcome.proof });

export const failed = (message) => ({ change: null, isSaving: false, message, proof: UNMEASURED });

export const rebuilding = (rebuild) => ({ change: null, isSaving: false, message: null, proof: rebuild.proof, rebuild });

export function sentenceOf({ message, notice, rebuild }) {
    return [message ?? rebuild?.sentence, notice].filter(Boolean).join(' ');
}

export function progressOf({ message, rebuild }) {
    if (isRunning(rebuild)) {
        return rebuild.progress;
    }

    return message && rebuild ? rebuild.sentence : '';
}

export function hiddenParts(state) {
    const { change, isOpen, isSaving, rebuild } = state;
    const isRebuilding = isRunning(rebuild);
    const isBusy = isSaving || isRebuilding;

    return {
        '.proof': isBusy && !change,
        '.proof__group--events': !change,
        '.spread': !change?.spread,
        '.timeline': !change,
        '.toolbar': !isOpen,
        '.toolbar__outcome': sentenceOf(state) === '',
        '.toolbar__progress': !isRebuilding,
        '.toolbar__rebuild': progressOf(state) === '',
        '.toolbar__see': !change,
    };
}
