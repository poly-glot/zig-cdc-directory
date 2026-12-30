package guru.junaid.directory.web;

import static org.assertj.core.api.Assertions.assertThat;

import guru.junaid.directory.catalog.RebuildState;
import guru.junaid.directory.catalog.RebuildStatus;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RebuildViewTest {

    @ParameterizedTest
    @CsvSource({
        "IDLE, true, idle, The search index is complete.",
        "RUNNING, false, running, Rebuilding the search index from MySQL",
        "FAILED, false, failed, The rebuild failed. The search index is not complete.",
        "FAILED, true, failed, The rebuild failed. The search index is complete again.",
        "DONE, true, done, 2 links rebuilt in 1 min 3 s."
    })
    void everyStateSaysWhatIsTrueOfTheIndex(RebuildState state, boolean isUsable, String name, String sentence) {
        var view = RebuildView.of(new RebuildStatus(state, isUsable, 2, 2L, null, 63.0, null));

        assertThat(view.state()).isEqualTo(name);
        assertThat(view.indexUsable()).isEqualTo(isUsable);
        assertThat(view.sentence()).isEqualTo(sentence);
    }
}
