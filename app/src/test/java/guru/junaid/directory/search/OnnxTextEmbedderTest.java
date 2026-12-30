package guru.junaid.directory.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.within;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class OnnxTextEmbedderTest {

    private static final String PINNED_QUERY = "free sheet music for classical guitar";
    private static final String QUERY_PREFIX = "Represent this sentence for searching relevant passages: ";
    private static final double LOWEST_COSINE_TO_REFERENCE = 0.999;

    private static OnnxTextEmbedder embedder;

    @BeforeAll
    static void loadModel() throws Exception {
        embedder = new OnnxTextEmbedder(TestModel.directory());
    }

    @AfterAll
    static void closeModel() throws Exception {
        embedder.close();
    }

    @Test
    void aQueryEmbedsLikeTheReference() throws IOException {
        float[] reference = reference();

        assertThat(cosine(embedder.embed(QUERY_PREFIX + PINNED_QUERY), reference)).isGreaterThan(LOWEST_COSINE_TO_REFERENCE);
        assertThat(embedder.query(PINNED_QUERY)).hasSize(OnnxTextEmbedder.DIMENSIONS);
        assertThat(cosine(floats(embedder.query(PINNED_QUERY)), reference)).isGreaterThan(LOWEST_COSINE_TO_REFERENCE);
    }

    @Test
    void textPastNinetySixTokensIsCut() {
        String ninetyThreeWords = "cat ".repeat(93);

        assertThat(embedder.document("", ninetyThreeWords + "cat dog", ""))
                .isEqualTo(embedder.document("", ninetyThreeWords + "cat bird", ""));
        assertThat(embedder.document("", ninetyThreeWords + "dog", ""))
                .isNotEqualTo(embedder.document("", ninetyThreeWords + "bird", ""));
    }

    @Test
    void aDocumentIsItsCategoryPathTitleAndDescription() {
        assertThat(OnnxTextEmbedder.documentText("Arts › Music", "Miles Davis", "Discography and photos."))
                .isEqualTo("Arts > Music. Miles Davis. Discography and photos.");
        assertThat(OnnxTextEmbedder.documentText("Arts › Music", "Miles Davis", "")).isEqualTo("Arts > Music. Miles Davis");
    }

    @Test
    void manyThreadsGetTheVectorsOneThreadGets() throws Exception {
        List<String> texts = IntStream.range(0, 200).mapToObj(number -> "chess opening number " + number).toList();
        List<byte[]> alone = texts.stream().map(embedder::query).toList();

        List<Callable<byte[]>> calls = texts.stream().<Callable<byte[]>>map(text -> () -> embedder.query(text)).toList();

        try (var threads = Executors.newFixedThreadPool(16)) {
            List<byte[]> together = threads.invokeAll(calls).stream().map(Future::resultNow).toList();

            assertThat(together).containsExactlyElementsOf(alone);
        }
    }

    @Test
    void quantizingScalesTheLargestComponentTo127AndRoundsHalvesAwayFromZero() {
        assertThat(OnnxTextEmbedder.quantize(new float[] {127, -127, 2.5f, -2.5f, 0.4f, 0}))
                .containsExactly(127, -127, 3, -3, 0, 0);
        assertThat(OnnxTextEmbedder.quantize(new float[] {0.5f, -1})).containsExactly(64, -127);
    }

    @Test
    void aVectorWithoutADirectionIsRefused() {
        assertThatIllegalArgumentException().isThrownBy(() -> OnnxTextEmbedder.quantize(new float[] {0, 0}));
        assertThatIllegalArgumentException().isThrownBy(() -> OnnxTextEmbedder.quantize(new float[] {1, Float.NaN}));
    }

    @Test
    void normalisationDoesNotChangeTheReferenceDirection() throws IOException {
        float[] reference = reference();

        assertThat(cosine(floats(OnnxTextEmbedder.quantize(reference)), reference)).isCloseTo(1, within(0.001));
    }

    private static float[] reference() throws IOException {
        try (var json = OnnxTextEmbedderTest.class.getResourceAsStream("/search/query_embedding_reference.json")) {
            return new JsonMapper().readValue(json, float[].class);
        }
    }

    private static float[] floats(byte[] bytes) {
        float[] floats = new float[bytes.length];

        for (int index = 0; index < bytes.length; index++) {
            floats[index] = bytes[index];
        }

        return floats;
    }

    private static double cosine(float[] left, float[] right) {
        double dot = 0;
        double leftSquared = 0;
        double rightSquared = 0;

        for (int index = 0; index < left.length; index++) {
            dot += left[index] * right[index];
            leftSquared += left[index] * left[index];
            rightSquared += right[index] * right[index];
        }

        return dot / Math.sqrt(leftSquared * rightSquared);
    }
}
