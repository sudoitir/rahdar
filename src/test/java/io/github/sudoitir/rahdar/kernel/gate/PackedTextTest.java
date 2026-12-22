package io.github.sudoitir.rahdar.kernel.gate;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PackedTextTest {

    @Test
    void aTextComesBackExactlyAsItWasGiven() {
        // The second "é" is two code points, which the canonical form of a plain text would make one.
        for (String text : new String[] {"", "{\"multiplier\":2.5,\"none\":null}", "é e\u0301 \n\t \uD83D\uDE00"}) {
            assertThat(PackedText.unpack(PackedText.pack(text))).isEqualTo(text);
        }
    }

    @Test
    void aLongDocumentFitsAmongTheParameters() {
        record Params(String document) {}
        String document = "{\"name\":\"orders\",\"routingTypes\":[\"ANYCAST\"]}".repeat(5_000);

        assertThat(CanonicalJson.write(new Params(PackedText.pack(document)))).hasSizeLessThan(CanonicalJson.MAX_BYTES);
    }
}
