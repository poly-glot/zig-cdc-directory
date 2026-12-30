package guru.junaid.directory.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class EventTextTest {

    private static final String VECTOR = vector(0);
    private static final String OTHER = vector(1);

    @Test
    void anUpdateSaysWhetherItsVectorChanged() {
        assertThat(EventText.shortened(update(VECTOR, OTHER))).isEqualTo(update("[384 numbers, changed]", "[384 numbers, changed]"));
        assertThat(EventText.shortened(update(VECTOR, VECTOR))).isEqualTo(update("[384 numbers, unchanged]", "[384 numbers, unchanged]"));
    }

    @Test
    void aLoneVectorHasNothingToBeComparedWith() {
        assertThat(EventText.shortened(update("null", VECTOR))).isEqualTo(update("null", "[384 numbers]"));
    }

    @Test
    void anEventWithoutAVectorIsLeftAsItIs() {
        var event = "{\"op\":\"c\",\"after\":{\"title\":\"A \\\"embedding\\\":[1,2] in quotes\"}}";

        assertThat(EventText.shortened(event)).isEqualTo(event);
    }

    private static String update(String before, String after) {
        return "{\"op\":\"u\",\"before\":{\"title\":\"Caf\u00e9 $1\",\"embedding\":" + before
                + ",\"id\":3},\"after\":{\"id\":3,\"embedding\":" + after + "}}";
    }

    private static String vector(int first) {
        return IntStream.range(first, first + 384).mapToObj(String::valueOf).collect(Collectors.joining(",", "[", "]"));
    }
}
