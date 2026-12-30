package guru.junaid.directory.catalog;

import java.time.Instant;
import java.util.List;

public record Change(ChangeKind kind, Instant committedAt, long categoryId, List<Long> linkIds, long rows) {}
