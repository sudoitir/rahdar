package io.github.sudoitir.rahdar.feature.estate;

import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FindResult;
import java.util.List;
import org.springframework.stereotype.Service;

/** Find across the visible clusters, from the cached names (ADR-0238 D5). */
@Service
public class EstateFindService {

    /** Fewer characters than this match nearly everything. */
    public static final int MIN_QUERY = 2;

    public static final int DEFAULT_LIMIT = 20;
    public static final int MAX_LIMIT = 50;

    public FindResult find(String query, List<String> kinds, Integer limit) {
        if (query == null || query.strip().length() < MIN_QUERY) {
            throw new QueryTooShortException(MIN_QUERY);
        }
        return new FindResult(List.of(), 0);
    }
}
