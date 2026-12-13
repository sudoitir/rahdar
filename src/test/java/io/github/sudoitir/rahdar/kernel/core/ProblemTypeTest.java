package io.github.sudoitir.rahdar.kernel.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

class ProblemTypeTest {

    @Test
    void aTypeKnowsItsAddressAndStatuses() {
        ProblemType type =
                ProblemType.define("stale-preview", "The preview is stale", "Preview again.", HttpStatus.CONFLICT);
        assertThat(type.uri().toString()).isEqualTo("https://rahdar.dev/problems/stale-preview");
        assertThat(type.statuses()).containsExactly(HttpStatus.CONFLICT);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"", "Upper", "1starts-with-digit", "has_underscore", "double--hyphen", "ends-", "-starts", "a b"
            })
    void aSlugThatIsNotKebabCaseIsRefused(String slug) {
        assertThatThrownBy(() -> ProblemType.define(slug, "Title", "Description.", HttpStatus.BAD_REQUEST))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aTypeNeedsATitleAndADescription() {
        assertThatThrownBy(() -> ProblemType.define("a-type", " ", "Description.", HttpStatus.BAD_REQUEST))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ProblemType.define("a-type", "Title", "", HttpStatus.BAD_REQUEST))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aProblemCanOnlyAnswerWithAStatusItsTypeDeclares() {
        ProblemType type =
                ProblemType.define("a-type", "Title", "Description.", HttpStatus.BAD_REQUEST, HttpStatus.CONFLICT);
        assertThat(Problems.of(type, HttpStatus.CONFLICT, "x").getStatus()).isEqualTo(409);
        assertThatThrownBy(() -> Problems.of(type, HttpStatus.NOT_FOUND, "x"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Problems.of(type, "x")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theTitleOfAProblemIsTheTitleOfItsType() {
        ProblemType type = ProblemType.define("a-type", "Fixed title", "Description.", HttpStatus.CONFLICT);
        assertThat(Problems.of(type, "whatever the cause").getTitle()).isEqualTo("Fixed title");
    }
}
