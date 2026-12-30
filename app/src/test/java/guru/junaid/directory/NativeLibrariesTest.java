package guru.junaid.directory;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import ai.onnxruntime.OrtEnvironment;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NativeLibrariesTest {

    private static final String TOKENIZER = """
            {"version": "1.0",
             "pre_tokenizer": {"type": "Whitespace"},
             "model": {"type": "WordLevel", "vocab": {"[UNK]": 0, "hello": 1}, "unk_token": "[UNK]"}}
            """;

    @Test
    void onnxRuntimeLoads() {
        assertThat(OrtEnvironment.getEnvironment().getVersion()).isNotBlank();
    }

    @Test
    void huggingFaceTokenizerLoads() throws IOException {
        var json = new ByteArrayInputStream(TOKENIZER.getBytes(UTF_8));

        try (var tokenizer = HuggingFaceTokenizer.newInstance(json, Map.of())) {
            assertThat(tokenizer.encode("hello").getIds()).containsExactly(1L);
        }
    }
}
