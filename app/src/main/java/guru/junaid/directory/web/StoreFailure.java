package guru.junaid.directory.web;

import guru.junaid.directory.catalog.Store;

class StoreFailure extends RuntimeException {

    private final Store store;

    StoreFailure(Store store, RuntimeException cause) {
        super(store + " could not answer", cause);
        this.store = store;
    }

    Store store() {
        return store;
    }
}
