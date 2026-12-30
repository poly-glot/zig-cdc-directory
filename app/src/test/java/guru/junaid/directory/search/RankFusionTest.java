package guru.junaid.directory.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class RankFusionTest {

    @Test
    void anItemInBothRankingsBeatsTheLeaderOfOne() {
        var fused = fuse(List.of("keyword-first", "both"), List.of("meaning-first", "both"));

        assertThat(fused).containsExactly("both", "keyword-first", "meaning-first");
    }

    @Test
    void equalScoresKeepTheOrderOfTheRankings() {
        assertThat(fuse(List.of("a", "b"), List.of("c", "d"))).containsExactly("a", "c", "b", "d");
    }

    @Test
    void anEmptyRankingLeavesTheOtherUntouched() {
        assertThat(fuse(List.of(), List.of("a", "b"))).containsExactly("a", "b");
        assertThat(fuse(List.of(), List.of())).isEmpty();
    }

    @Test
    void theSameIdentityIsKeptOnceWithItsFirstVersion() {
        var fused = RankFusion.fuse(List.of(List.of("1:old"), List.of("1:new")), item -> item.charAt(0));

        assertThat(fused).containsExactly("1:old");
    }

    @SafeVarargs
    private static List<String> fuse(List<String>... rankings) {
        return RankFusion.fuse(List.of(rankings), Function.identity());
    }
}
