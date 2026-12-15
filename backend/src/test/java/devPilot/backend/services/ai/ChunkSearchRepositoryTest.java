package devPilot.backend.services.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ChunkSearchRepositoryTest {

    @Test
    void toVectorLiteralFormatsValuesAsPgvectorArray() {
        assertThat(ChunkSearchRepository.toVectorLiteral(new float[] {0.5f, -1f, 2.25f}))
                .isEqualTo("[0.5,-1.0,2.25]");
    }

    @Test
    void toVectorLiteralOfEmptyArrayIsEmptyBrackets() {
        assertThat(ChunkSearchRepository.toVectorLiteral(new float[0])).isEqualTo("[]");
    }
}
