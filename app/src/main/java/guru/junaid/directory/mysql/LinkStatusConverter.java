package guru.junaid.directory.mysql;

import guru.junaid.directory.catalog.LinkStatus;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.util.Locale;

@Converter
class LinkStatusConverter implements AttributeConverter<LinkStatus, String> {

    @Override
    public String convertToDatabaseColumn(LinkStatus status) {
        return status.name().toLowerCase(Locale.ROOT);
    }

    @Override
    public LinkStatus convertToEntityAttribute(String value) {
        return LinkStatus.valueOf(value.toUpperCase(Locale.ROOT));
    }
}
