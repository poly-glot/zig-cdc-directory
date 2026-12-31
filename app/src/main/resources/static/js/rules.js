const DASH = '–';

export const UNMEASURED = {
    behind: DASH,
    binary: DASH,
    checksums: `Checksums ${DASH}`,
    elasticsearch: DASH,
    inSync: null,
    memory: DASH,
    mysql: DASH,
};

export function syncSentence(inSync, other) {
    const withOther = other ? ` with ${other}` : '';

    if (inSync === null) {
        return `Sync${withOther}: ${DASH}`;
    }

    return inSync ? `In sync${withOther}` : `Not in sync${withOther}`;
}

export function payload(action, current, values) {
    const { status, ...rest } = values;
    const isStatusChosen = status !== undefined && status !== current.link?.status;

    return {
        ...rest,
        ...(isStatusChosen && { status }),
        ...(action.bulk && { links: current.links }),
        ...action.adds?.(current),
    };
}

export function categoryAfter(action, { category, link }, { select }) {
    const isLinkChange = action.bulk || link;

    return isLinkChange ? (category ?? select) : select;
}

export function deskAfter(select, { category, listed }) {
    const next = select ?? category;
    const page = String(next) === category ? listed : 1;

    return `/admin/desk/${next}?page=${page}`;
}

export function tabAfter(key, at, count) {
    const moves = new Map([
        ['ArrowLeft', at - 1],
        ['ArrowRight', at + 1],
        ['End', count - 1],
        ['Home', 0],
    ]);
    const next = moves.get(key);

    return next === undefined ? null : (next + count) % count;
}
