package io.github.sudoitir.rahdar.kernel.audit;

/**
 * An event's parameters as they are read, exported and handed on: without the hashes that older releases wrote. A plain
 * hash of something short or common lets whoever reads it check a guess of what it was taken of.
 */
final class ShownParams {

    /** SQL over {@code audit_event}: the hash of a gated request, and those of a produced record's parts, left out. */
    static final String SQL = """
            (CASE WHEN jsonb_typeof(params) IS DISTINCT FROM 'object' THEN params
                WHEN action <> 'PRODUCE_RECORD' THEN params - 'paramsHash'
                ELSE (params #- '{key,sha256}' #- '{value,sha256}')
                    || CASE WHEN jsonb_typeof(params -> 'headers') = 'array'
                        THEN jsonb_build_object('headers', (SELECT coalesce(jsonb_agg(
                                CASE WHEN jsonb_typeof(h) = 'object' THEN h - 'sha256' ELSE h END), '[]'::jsonb)
                            FROM jsonb_array_elements(params -> 'headers') h))
                        ELSE '{}'::jsonb END
                END)::text""";

    private ShownParams() {}
}
