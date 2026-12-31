const failed = (failure, status = 0) => ({ body: null, failure, status });

async function request(url, options, read) {
    const response = await fetch(url, options).catch(() => null);

    if (!response) {
        return failed('The server did not answer.');
    }

    const { ok, status } = response;
    const body = await read(response).catch(() => null);

    if (!ok) {
        return failed(body?.message ?? `The server answered ${status}.`, status);
    }

    return body === null ? failed('The answer of the server could not be read.', status) : { body, failure: null, status };
}

export const readHtml = (url) => request(url, {}, (response) => response.text());

export const readJson = (url) => request(url, {}, (response) => response.json());

export function postJson(url, values) {
    const options = {
        body: JSON.stringify(values),
        headers: { 'Content-Type': 'application/json' },
        method: 'POST',
    };

    return request(url, options, (response) => response.json());
}

export function latest(read) {
    let ticket = 0;

    return async (url) => {
        const mine = ++ticket;
        const answer = await read(url);

        return mine === ticket ? answer : null;
    };
}
