package io.github.sudoitir.rahdar.feature.estate.web;

import io.github.sudoitir.rahdar.feature.estate.EstateRange;
import org.springframework.core.convert.converter.Converter;
import org.springframework.stereotype.Component;

/** Reads a {@code range} request value such as {@code 6h} as the range it names; any other value is refused. */
@Component
class EstateRangeConverter implements Converter<String, EstateRange> {

    @Override
    public EstateRange convert(String source) {
        return EstateRange.ofWire(source.trim()).orElseThrow(() -> new IllegalArgumentException(source));
    }
}
