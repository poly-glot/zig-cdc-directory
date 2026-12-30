package guru.junaid.directory.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EventTextTest {

    private static final String VECTOR = "[-128,-1,0,1,127]";
    private static final String OTHER = "[-128,-1,0,1,126]";

    @Test
    void anUpdateSaysThatItsVectorChanged() {
        assertThat(EventText.shortened(update(VECTOR, OTHER)))
                .isEqualTo(update("[5 numbers, changed]", "[5 numbers, changed]"));
    }

    @Test
    void anUpdateSaysThatItsVectorDidNotChange() {
        assertThat(EventText.shortened(update(VECTOR, VECTOR)))
                .isEqualTo(update("[5 numbers, unchanged]", "[5 numbers, unchanged]"));
    }

    @Test
    void theNumbersOfEachVectorAreCounted() {
        assertThat(EventText.shortened(update("[7,-7]", "[1,2,3]")))
                .isEqualTo(update("[2 numbers, changed]", "[3 numbers, changed]"));
    }

    @Test
    void aCreatedRowHasNoEarlierVectorToCompareWith() {
        assertThat(EventText.shortened(create(VECTOR))).isEqualTo(create("[5 numbers]"));
    }

    @Test
    void aDeletedRowHasNoLaterVectorToCompareWith() {
        assertThat(EventText.shortened(delete(VECTOR))).isEqualTo(delete("[5 numbers]"));
    }

    @Test
    void whatOnlyLooksLikeAVectorInsideATitleIsLeftAlone() {
        var event = """
                {"op":"c","before":null,"after":{"title":"A \\"embedding\\":[1,2] in quotes"}}""";

        assertThat(EventText.shortened(event)).isEqualTo(event);
    }

    @Test
    void anEventWithoutAVectorIsLeftAsItIs() {
        var event = """
                {"op":"c","before":null,"after":{"id":3,"name":"Guitar"}}""";

        assertThat(EventText.shortened(event)).isEqualTo(event);
    }

    private static String create(String vector) {
        return """
                {"op":"c","before":null,"after":{"id":3,"embedding":%s}}""".formatted(vector);
    }

    private static String update(String before, String after) {
        return """
                {"op":"u","before":{"title":"Café $1","embedding":%s,"id":3},"after":{"id":3,"embedding":%s}}"""
                .formatted(before, after);
    }

    private static String delete(String vector) {
        return """
                {"op":"d","before":{"id":3,"embedding":%s},"after":null}""".formatted(vector);
    }
}
