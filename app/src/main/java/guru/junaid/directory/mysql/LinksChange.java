package guru.junaid.directory.mysql;

import guru.junaid.directory.catalog.Change;

public record LinksChange(Change change, int changed, String place) {}
