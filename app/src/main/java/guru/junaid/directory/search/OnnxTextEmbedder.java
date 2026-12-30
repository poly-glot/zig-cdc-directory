package guru.junaid.directory.search;

import static java.util.function.Predicate.not;
import static java.util.stream.Collectors.joining;

import ai.djl.huggingface.tokenizers.Encoding;
import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import guru.junaid.directory.catalog.Category;
import guru.junaid.directory.catalog.TextEmbedder;
import java.io.IOException;
import java.nio.LongBuffer;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
final class OnnxTextEmbedder implements TextEmbedder, AutoCloseable {

    static final int DIMENSIONS = 384;

    private static final int MAX_TOKENS = 96;
    private static final float LARGEST_COMPONENT = 127;
    private static final String QUERY_PREFIX = "Represent this sentence for searching relevant passages: ";

    private final OrtEnvironment environment = OrtEnvironment.getEnvironment();
    private final HuggingFaceTokenizer tokenizer;
    private final OrtSession session;

    OnnxTextEmbedder(@Value("${EMBEDDING_MODEL_DIR:../models/bge-small-en-v1.5}") String modelDirectory)
            throws IOException, OrtException {
        Path directory = Path.of(modelDirectory);

        tokenizer = HuggingFaceTokenizer.builder()
                .optTokenizerPath(directory.resolve("tokenizer.json"))
                .optMaxLength(MAX_TOKENS)
                .optPadding(false)
                .optTruncation(true)
                .build();

        try (var options = new OrtSession.SessionOptions()) {
            options.setInterOpNumThreads(1);
            options.setIntraOpNumThreads(1);
            session = environment.createSession(directory.resolve("model_quantized.onnx").toString(), options);
        }
    }

    @Override
    public byte[] document(String categoryPath, String title, String description) {
        return quantize(embed(documentText(categoryPath, title, description)));
    }

    @Override
    public byte[] query(String text) {
        return quantize(embed(QUERY_PREFIX + text));
    }

    @Override
    public void close() throws OrtException {
        session.close();
        tokenizer.close();
    }

    static String documentText(String categoryPath, String title, String description) {
        return Stream.of(categoryPath.replace(Category.PATH_SEPARATOR, " > "), title, description)
                .filter(not(String::isEmpty))
                .collect(joining(". "))
                .trim();
    }

    float[] embed(String text) {
        Encoding encoding = tokenizer.encode(text);

        try (var ids = tensor(encoding.getIds());
                var mask = tensor(encoding.getAttentionMask());
                var types = tensor(encoding.getTypeIds());
                var output = session.run(Map.of("input_ids", ids, "attention_mask", mask, "token_type_ids", types))) {
            return firstTokenVector((OnnxTensor) output.get(0));
        } catch (OrtException failure) {
            throw new IllegalStateException("The embedding model failed on a text of " + text.length() + " characters", failure);
        }
    }

    static byte[] quantize(float[] embedding) {
        float inverseNorm = 1 / norm(embedding);
        float largest = 0;

        for (float component : embedding) {
            largest = Math.max(largest, Math.abs(component * inverseNorm));
        }

        float scale = largest / LARGEST_COMPONENT;
        byte[] quantized = new byte[embedding.length];

        for (int index = 0; index < embedding.length; index++) {
            quantized[index] = (byte) roundHalfAwayFromZero(embedding[index] * inverseNorm / scale);
        }

        return quantized;
    }

    private OnnxTensor tensor(long[] values) throws OrtException {
        return OnnxTensor.createTensor(environment, LongBuffer.wrap(values), new long[] {1, values.length});
    }

    private static float[] firstTokenVector(OnnxTensor lastHiddenState) {
        float[] vector = new float[DIMENSIONS];
        lastHiddenState.getFloatBuffer().get(vector);

        return vector;
    }

    private static float norm(float[] embedding) {
        float squared = 0;

        for (float component : embedding) {
            squared += component * component;
        }

        if (squared <= 0 || !Float.isFinite(squared)) {
            throw new IllegalArgumentException("An embedding needs a finite, non-zero length");
        }

        return (float) Math.sqrt(squared);
    }

    private static int roundHalfAwayFromZero(float value) {
        int magnitude = Math.round(Math.abs(value));

        return value < 0 ? -magnitude : magnitude;
    }
}
