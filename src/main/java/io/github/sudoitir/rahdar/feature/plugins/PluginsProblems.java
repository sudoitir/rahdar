package io.github.sudoitir.rahdar.feature.plugins;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.CONTENT_TOO_LARGE;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.TOO_MANY_REQUESTS;
import static org.springframework.http.HttpStatus.UNPROCESSABLE_CONTENT;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of plugin administration (ADR-0260). */
public final class PluginsProblems {

    public static final ProblemType PLUGIN_REFUSED = ProblemType.define(
            "plugin-refused",
            "Refused",
            "A plugin action was refused, and the violations property lists every reason with what the plugin author or the operator must change. The status says what kind of refusal it was: not found, bad input, too large, a conflict or an unprocessable plugin.",
            NOT_FOUND,
            BAD_REQUEST,
            CONTENT_TOO_LARGE,
            CONFLICT,
            UNPROCESSABLE_CONTENT);

    public static final ProblemType CONFIGURED_KEY = ProblemType.define(
            "configured-key",
            "Refused",
            "A trusted publisher key that the configuration pins cannot be changed or removed here. Change the installation's configuration instead.",
            CONFLICT);

    public static final ProblemType PLUGIN_INSTALL_INTERACTIVE_ONLY = ProblemType.define(
            "plugin-install-interactive-only",
            "Not allowed",
            "Plugins are installed from a signed-in browser session, never with an API token. Sign in to the console and install it there.",
            FORBIDDEN);

    public static final ProblemType PLUGIN_INSTALLER_REQUIRED = ProblemType.define(
            "plugin-installer-required",
            "Not allowed",
            "Only someone who can install plugins can do this. Ask an existing installer to add you.",
            FORBIDDEN);

    public static final ProblemType PLUGIN_UPLOAD_DISABLED = ProblemType.define(
            "plugin-upload-disabled",
            "Not allowed",
            "Installing and updating plugins is switched off on this installation (rahdar.plugins.upload.enabled=false). An operator can switch it on.",
            FORBIDDEN);

    public static final ProblemType PLUGIN_UPLOAD_RATE_LIMITED = ProblemType.define(
            "plugin-upload-rate-limited",
            "Not allowed",
            "The user already uploaded the most plugins allowed in an hour. Try again later.",
            TOO_MANY_REQUESTS);

    public static final ProblemType PLUGIN_TOO_LARGE = ProblemType.define(
            "plugin-too-large",
            "Too large",
            "The uploaded plugin file is larger than the limit. Upload a smaller file.",
            CONTENT_TOO_LARGE);

    private PluginsProblems() {}
}
