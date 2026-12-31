import { readJson } from './server.js';

const POLL_MS = 1000;

const pause = () => new Promise((resolve) => setTimeout(resolve, POLL_MS));

let follower = 0;

export async function followRebuild(first, show) {
    const mine = ++follower;
    let isUsable = first.indexUsable;

    while (!isUsable) {
        await pause();

        const { body } = await readJson('/admin/rebuild');

        if (mine !== follower) {
            return;
        }

        if (body) {
            show(body);
            isUsable = body.indexUsable;
        }
    }
}
