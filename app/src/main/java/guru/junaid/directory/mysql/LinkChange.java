package guru.junaid.directory.mysql;

import guru.junaid.directory.catalog.Change;
import guru.junaid.directory.catalog.LinkStatus;

public record LinkChange(Change change, LinkStatus status, String movedTo) {}
