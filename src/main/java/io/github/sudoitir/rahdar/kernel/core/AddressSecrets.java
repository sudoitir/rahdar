package io.github.sudoitir.rahdar.kernel.core;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What is written into an address to sign in with: an account before its host ({@code user:password@host}), and a
 * password or a token among its parameters. An address with an account is refused before anything keeps it, and one that
 * is shown is shown without either.
 *
 * <p>It reads the text and not a parsed URL: what does not parse, such as a host with an underscore or a password with a
 * {@code ^} or a {@code /} in it, is kept and shown like any other address. For a sentence that may have an address in it,
 * see {@link SecretRedactor}.
 */
public final class AddressSecrets {

    /** A scheme, and the bracket a list of addresses may open with. */
    private static final Pattern SCHEME = Pattern.compile("\\(?+(?:[A-Za-z][A-Za-z0-9_+.-]*+://|//)");

    /** Every run is possessive and stops where the next one can start, so a long address is read once. */
    private static final Pattern PARAMETER = Pattern.compile("([?&][^=&?]*+=)[^&]*+");

    private static final List<String> SECRET_NAMES = List.of("password", "secret", "token", "key");

    private AddressSecrets() {}

    /** Whether an account stands before the host. */
    public static boolean hasAccount(String address) {
        return address != null && accountEnd(address, hostStart(address)) >= 0;
    }

    /** The address without the account before its host. */
    public static String withoutAccount(String address) {
        if (address == null) {
            return null;
        }
        int start = hostStart(address);
        int at = accountEnd(address, start);
        return at < 0 ? address : address.substring(0, start) + address.substring(at + 1);
    }

    /** The address as it may be shown: without the account, and with a password or token among its parameters masked. */
    public static String withoutSecrets(String address) {
        if (address == null) {
            return null;
        }
        return PARAMETER
                .matcher(withoutAccount(address))
                .replaceAll(parameter -> Matcher.quoteReplacement(
                        isSecret(parameter.group(1)) ? parameter.group(1) + SecretRedactor.MASK : parameter.group()));
    }

    private static int hostStart(String address) {
        Matcher scheme = SCHEME.matcher(address);
        return scheme.lookingAt() ? scheme.end() : 0;
    }

    /** Where the {@code @} that ends the account is, or -1. */
    private static int accountEnd(String address, int start) {
        int end = start;
        while (end < address.length() && "/?#".indexOf(address.charAt(end)) < 0) {
            end++;
        }
        int at = address.lastIndexOf('@', end - 1);
        if (at >= start) {
            return at;
        }
        // A password may have a slash in it: what follows the colon is then no port, and the account goes on.
        int colon = address.indexOf(':', start);
        boolean endsInPort = colon < 0
                || colon >= end
                || address.charAt(start) == '['
                || address.substring(colon + 1, end).chars().allMatch(Character::isDigit);
        return endsInPort ? -1 : address.lastIndexOf('@');
    }

    private static boolean isSecret(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return SECRET_NAMES.stream().anyMatch(lower::contains);
    }
}
