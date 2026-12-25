package io.github.sudoitir.rahdar.platform.clusters;

import java.util.List;
import java.util.Map;

/** Clusters that are kept elsewhere and are reached with a certificate too. */
public interface CertificateUsers {

    /** The names of the clusters that use each certificate, by the certificate's name. */
    Map<String, List<String>> byCertificate();
}
