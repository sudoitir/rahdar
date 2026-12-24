package io.github.sudoitir.rahdar.kernel.security;

import io.github.sudoitir.rahdar.kernel.security.PluginGrants.Holder;
import java.util.List;

/** The API tokens that were given a permission. Implemented where tokens are kept. */
public interface TokenGrantHolders {

    /** The tokens in use with a permission that starts with {@code prefix}, by name. */
    List<Holder> withPrefix(String prefix);
}
