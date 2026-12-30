package guru.junaid.directory.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;

final class TestModel {

    private TestModel() {}

    static String directory() {
        Path directory = Path.of(System.getenv().getOrDefault("EMBEDDING_MODEL_DIR", "../models/bge-small-en-v1.5"));

        assertThat(directory.resolve("model_quantized.onnx"))
                .as("the embedding model; run fetch-model.sh or set EMBEDDING_MODEL_DIR")
                .exists();

        return directory.toString();
    }
}
