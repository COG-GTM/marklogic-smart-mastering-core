package org.example.synthetic.xdr;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A minimal TCP forwarder that stands in for the network link between the two
 * domains. down() refuses new connections and cuts the open ones; up() restores
 * the link on the same port.
 */
final class LinkProxy {
    private final String host;
    private final int port;
    private final int listenPort;
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();
    private volatile ServerSocket server;

    LinkProxy(String host, int port) throws IOException {
        this.host = host;
        this.port = port;
        try (ServerSocket probe = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            this.listenPort = probe.getLocalPort();
        }
        up();
    }

    int port() {
        return listenPort;
    }

    synchronized void up() throws IOException {
        if (server != null) {
            return;
        }
        ServerSocket listening = new ServerSocket(listenPort, 50, InetAddress.getLoopbackAddress());
        server = listening;
        Thread.ofVirtual().start(() -> accept(listening));
    }

    synchronized void down() throws IOException {
        if (server == null) {
            return;
        }
        server.close();
        server = null;
        for (Socket socket : open) {
            socket.close();
        }
        open.clear();
    }

    private void accept(ServerSocket listening) {
        while (!listening.isClosed()) {
            try {
                Socket client = listening.accept();
                Socket upstream = new Socket(host, port);
                if (!register(listening, client, upstream)) {
                    client.close();
                    upstream.close();
                    return;
                }
                Thread.ofVirtual().start(() -> pipe(client, upstream));
                Thread.ofVirtual().start(() -> pipe(upstream, client));
            } catch (IOException e) {
                // closed by down(), or the upstream refused
            }
        }
    }

    /** False when the link went down between accepting the connection and now. */
    private synchronized boolean register(ServerSocket listening, Socket client, Socket upstream) {
        if (server != listening) {
            return false;
        }
        open.add(client);
        open.add(upstream);
        return true;
    }

    private void pipe(Socket from, Socket to) {
        try (from; to) {
            InputStream in = from.getInputStream();
            OutputStream out = to.getOutputStream();
            in.transferTo(out);
        } catch (IOException e) {
            // link cut
        } finally {
            open.remove(from);
            open.remove(to);
        }
    }
}
