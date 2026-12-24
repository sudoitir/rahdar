package io.github.sudoitir.rahdar.feature.auditexport.wire;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Opens the connections of one sender. Each socket looks at the address it is told to connect to, so a name that stands for
 * another address by then gets nowhere. It connects directly: behind a proxy nobody could look at the address. TLS always
 * checks the certificate and the name in it.
 */
final class GuardedConnections {

    private final SSLContext tls;
    private final DestinationAddresses addresses;

    private volatile Socket current;
    private volatile boolean aborted;

    GuardedConnections(SSLContext tls, DestinationAddresses addresses) {
        this.tls = tls;
        this.addresses = addresses;
    }

    SSLSocket open(String host, int port, Duration timeout) throws IOException {
        int millis = (int) timeout.toMillis();
        Socket plain = unconnected();
        try {
            plain.connect(new InetSocketAddress(host, port), millis);
            plain.setSoTimeout(millis);
            SSLSocket secured = secured(plain, host, port, true);
            secured.startHandshake();
            return secured;
        } catch (IOException e) {
            plain.close();
            throw e;
        }
    }

    /** What an {@code HttpsURLConnection} makes its sockets with. */
    SSLSocketFactory factory() {
        return new Factory();
    }

    void abort() {
        aborted = true;
        Socket open = current;
        if (open != null) {
            try {
                open.close();
            } catch (IOException _) {
                // It is given up anyway.
            }
        }
    }

    private Socket unconnected() throws IOException {
        Socket socket = new GuardedSocket();
        current = socket;
        if (aborted) {
            socket.close();
        }
        return socket;
    }

    private SSLSocket secured(Socket plain, String host, int port, boolean autoClose) throws IOException {
        SSLSocket socket = (SSLSocket) tls.getSocketFactory().createSocket(plain, host, port, autoClose);
        SSLParameters parameters = socket.getSSLParameters();
        parameters.setEndpointIdentificationAlgorithm("HTTPS");
        socket.setSSLParameters(parameters);
        return socket;
    }

    private final class GuardedSocket extends Socket {

        GuardedSocket() {
            super(Proxy.NO_PROXY);
        }

        @Override
        public void connect(SocketAddress endpoint) throws IOException {
            connect(endpoint, 0);
        }

        @Override
        public void connect(SocketAddress endpoint, int timeout) throws IOException {
            if (!(endpoint instanceof InetSocketAddress target) || target.isUnresolved()) {
                throw new UnknownHostException("The host has no address.");
            }
            addresses.require(target.getAddress());
            super.connect(target, timeout);
        }
    }

    /** Only the two ways the JDK's client uses; any other would connect without looking. */
    private final class Factory extends SSLSocketFactory {

        @Override
        public Socket createSocket() throws IOException {
            return unconnected();
        }

        @Override
        public Socket createSocket(Socket plain, String host, int port, boolean autoClose) throws IOException {
            if (!(plain instanceof GuardedSocket)) {
                throw new IOException("A connection that was not checked is not used.");
            }
            return secured(plain, host, port, autoClose);
        }

        @Override
        public Socket createSocket(String host, int port) throws IOException {
            throw unchecked();
        }

        @Override
        public Socket createSocket(String host, int port, InetAddress local, int localPort) throws IOException {
            throw unchecked();
        }

        @Override
        public Socket createSocket(InetAddress host, int port) throws IOException {
            throw unchecked();
        }

        @Override
        public Socket createSocket(InetAddress host, int port, InetAddress local, int localPort) throws IOException {
            throw unchecked();
        }

        private static IOException unchecked() {
            return new IOException("A connection is only opened where its address is checked.");
        }

        @Override
        public String[] getDefaultCipherSuites() {
            return tls.getSocketFactory().getDefaultCipherSuites();
        }

        @Override
        public String[] getSupportedCipherSuites() {
            return tls.getSocketFactory().getSupportedCipherSuites();
        }
    }
}
