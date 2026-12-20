package io.github.sudoitir.rahdar.kernel.core.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** A body that cannot be read is answered with the field it failed on, never with the parser's message. */
class UnreadableBodyFieldTest {

    record Body(String planHash, boolean override, List<Item> items) {}

    record Item(int count) {}

    private final JsonMapper mapper = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .build();

    @Test
    void aMissingPrimitiveIsNamed() {
        Throwable e = catchThrowable(() -> mapper.readValue("{\"planHash\":\"h\",\"items\":[]}", Body.class));

        assertThat(ApiExceptionHandler.fieldOf(e)).isEqualTo("override");
    }

    @Test
    void aNestedFieldIsNamedWithItsPath() {
        Throwable e = catchThrowable(() ->
                mapper.readValue("{\"planHash\":\"h\",\"override\":false,\"items\":[{\"count\":\"x\"}]}", Body.class));

        assertThat(ApiExceptionHandler.fieldOf(e)).isEqualTo("items[0].count");
    }

    @Test
    void aBodyThatIsNotJsonNamesNoField() {
        Throwable e = catchThrowable(() -> mapper.readValue("not json", Body.class));

        assertThat(ApiExceptionHandler.fieldOf(e)).isNull();
    }
}
