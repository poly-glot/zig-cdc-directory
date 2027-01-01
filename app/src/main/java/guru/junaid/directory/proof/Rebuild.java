package guru.junaid.directory.proof;

import guru.junaid.directory.catalog.RebuildStatus;

interface Rebuild {
    boolean isPossible();
    void start();
    int begun();
    RebuildStatus status();
    RebuildStatus latest();
}
