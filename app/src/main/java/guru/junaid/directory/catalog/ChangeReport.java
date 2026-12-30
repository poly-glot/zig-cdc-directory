package guru.junaid.directory.catalog;

import java.util.List;

public record ChangeReport(Long documents, Stages stages, List<String> events, SearchCheck search,
                           ConnectorFigures connector) {}
