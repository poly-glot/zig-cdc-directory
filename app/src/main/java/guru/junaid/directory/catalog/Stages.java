package guru.junaid.directory.catalog;

import java.time.Duration;

public record Stages(Duration read, Duration acknowledged, Duration searchable) {}
