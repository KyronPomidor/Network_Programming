package org.example;

import java.io.BufferedWriter;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

public class Chat implements Runnable, AutoCloseable {
    private static final int MAX_PACKET_SIZE = 4096;
    private final String name;
    private final String id = UUID.randomUUID().toString();
    private final int port;
    private final InetAddress group;
    private final MulticastSocket socket; // Shared port: receives the general channel.
    private final MulticastSocket privateSocket; // Own port: sends everything, receives private.
    private final Crypto crypto;
    private final BufferedWriter log;
    private final String logFile;
    private final Thread receiver = new Thread(this);
    private final Thread privateReceiver = new Thread(this::receivePrivate);
    private final Map<String, Peer> users = new HashMap<>();
    private boolean joined;
    private boolean nameTaken;
    private long lastHeartbeat;

    public Chat(String name, int port, NetworkInterface network, String passphrase)
            throws IOException, GeneralSecurityException {
        crypto = new Crypto(passphrase);
        this.name = name;
        this.port = port;
        group = InetAddress.getByName("239.1.2.3");
        logFile = "chat-" + ProcessHandle.current().pid() + ".log";
        log = Files.newBufferedWriter(Path.of(logFile));

        socket = new MulticastSocket(null);
        try {
            // Reuse must be enabled before binding the shared port.
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress("0.0.0.0", port));
            socket.setSoTimeout(200);
            socket.joinGroup(new InetSocketAddress(group, port), network);
        } catch (IOException e) {
            socket.close();
            log.close();
            throw e;
        }

        // Port 0 gives every peer a different port, even on the same computer.
        privateSocket = new MulticastSocket(null);
        try {
            privateSocket.setReuseAddress(false);
            privateSocket.bind(new InetSocketAddress("0.0.0.0", 0));
            privateSocket.setNetworkInterface(network);
            privateSocket.setTimeToLive(1);
            privateSocket.setSoTimeout(200);
            privateSocket.setOption(java.net.StandardSocketOptions.IP_MULTICAST_LOOP, true);
        } catch (IOException e) {
            privateSocket.close();
            socket.close();
            log.close();
            throw e;
        }
    }

    public boolean start() throws IOException, InterruptedException {
        receiver.start();
        privateReceiver.start();
        sendPacket("JOIN", "");
        // The receiver collects immediate replies while we wait for name conflicts.
        Thread.sleep(800);
        synchronized (this) {
            if (nameTaken) {
                System.out.println("Name is already in use. Choose another name.");
                return false;
            }
            joined = true;
            lastHeartbeat = System.nanoTime();
            sendPacket("READY", "");
            return true;
        }
    }

    public String getLogFile() {
        return logFile;
    }

    public synchronized void showUsers() {
        System.out.println("Online users:");
        System.out.println("  " + name + " (you)");
        for (Peer peer : users.values()) {
            System.out.println("  " + peer.name + " "
                    + peer.endpoint.getAddress().getHostAddress() + ":" + peer.endpoint.getPort());
        }
    }

    public synchronized void send(String text) throws IOException {
        if (!canSend(text)) {
            return;
        }
        sendPacket("TEXT", text);
        // Our message is displayed only when it comes back through multicast.
    }

    public synchronized void sendPrivate(String peerName, String text)
            throws IOException, GeneralSecurityException {
        if (!canSend(text)) {
            return;
        }
        for (Map.Entry<String, Peer> user : users.entrySet()) {
            Peer peer = user.getValue();
            if (peer.name.equals(peerName)) {
                // Sender ID, sender name and receiver ID are authenticated too.
                String header = id + "\t" + name + "\t" + user.getKey();
                sendPacket("PRIVATE", crypto.encrypt(text, header), peer.endpoint);
                System.out.println("[private to " + peerName + "] " + name + ": " + text);
                return;
            }
        }
        System.out.println("User " + peerName + " is not online.");
    }

    private boolean canSend(String text) {
        if (!joined) {
            System.out.println("You have not joined the chat.");
            return false;
        }
        if (text.codePointCount(0, text.length()) > 500) {
            System.out.println("A message can have at most 500 characters.");
            return false;
        }
        return true;
    }

    // Sends to everybody through the multicast group.
    private void sendPacket(String kind, String text) throws IOException {
        sendPacket(kind, text, new InetSocketAddress(group, port));
    }

    private synchronized void sendPacket(String kind, String text, InetSocketAddress target)
            throws IOException {
        String message = "LANCHAT2\t" + kind + "\t" + id + "\t" + name + "\t" + text;
        byte[] data = message.getBytes(StandardCharsets.UTF_8);
        DatagramPacket packet = new DatagramPacket(data, data.length, target);
        // The source port tells the others where to send our private messages.
        privateSocket.send(packet);
        writeLog("SEND", packet, kind);
    }

    @Override
    public void run() {
        receive(socket);
    }

    private void receivePrivate() {
        receive(privateSocket);
    }

    private void receive(DatagramSocket source) {
        byte[] buffer = new byte[65535];
        while (!source.isClosed()) {
            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
            try {
                try {
                    source.receive(packet);
                    readPacket(packet);
                } catch (SocketTimeoutException e) {
                    // Wake up even when the network is silent.
                }
                updateUsers();
            } catch (SocketException e) {
                if (!source.isClosed()) {
                    System.out.println("Receive error: " + e.getMessage());
                }
                break;
            } catch (IOException e) {
                System.out.println("Receive or log error: " + e.getMessage());
                break;
            }
        }
    }

    private void readPacket(DatagramPacket packet) throws IOException {
        writeLog("RECEIVE", packet, "unvalidated");
        if (packet.getLength() > MAX_PACKET_SIZE) {
            writeLog("DROP", packet, "too-large");
            return;
        }

        String message;
        try {
            message = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(packet.getData(), packet.getOffset(),
                            packet.getLength())).toString();
        } catch (CharacterCodingException e) {
            writeLog("DROP", packet, "invalid-UTF8");
            return;
        }

        String[] parts = message.split("\t", 5);
        if (!isValid(parts)) {
            writeLog("DROP", packet, "invalid-message");
            return;
        }
        if (parts[1].equals("PRIVATE")) {
            // Our ID is in the header, so a message meant for another peer is rejected.
            try {
                parts[4] = crypto.decrypt(parts[4], parts[2] + "\t" + parts[3] + "\t" + id);
            } catch (GeneralSecurityException e) {
                writeLog("DROP", packet, "cannot-decrypt");
                return;
            }
            if (!isValidText(parts[4])) {
                writeLog("DROP", packet, "invalid-message");
                return;
            }
        }
        writeLog("ACCEPT", packet, parts[1]);
        handleMessage(parts, new InetSocketAddress(packet.getAddress(), packet.getPort()));
    }

    private boolean isValid(String[] parts) {
        if (parts.length != 5 || !parts[0].equals("LANCHAT2")
                || !parts[2].matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
                || parts[3].isBlank() || parts[3].length() > 32
                || parts[3].contains("\n") || parts[3].contains("\r")) {
            return false;
        }

        switch (parts[1]) {
            case "JOIN":
            case "READY":
            case "HEARTBEAT":
            case "LEAVE":
                return parts[4].isEmpty();
            case "HELLO":
            case "TAKEN":
                return parts[4].matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
            case "TEXT":
                return isValidText(parts[4]);
            case "PRIVATE":
                return parts[4].matches("[A-Za-z0-9+/]+={0,2}");
            default:
                return false;
        }
    }

    private boolean isValidText(String text) {
        return !text.isBlank() && !text.contains("\n") && !text.contains("\r")
                && text.codePointCount(0, text.length()) <= 500;
    }

    private synchronized void handleMessage(String[] parts, InetSocketAddress endpoint)
            throws IOException {
        String kind = parts[1];
        String peerId = parts[2];
        String peerName = parts[3];
        String text = parts[4];

        if (peerId.equals(id)) {
            if (kind.equals("TEXT") && joined) {
                System.out.println("[general] " + name + ": " + text);
            }
            return;
        }

        if (kind.equals("TAKEN")) {
            if (text.equals(id) && peerName.equals(name)) {
                nameTaken = true;
                joined = false;
            }
            return;
        }

        if (kind.equals("JOIN")) {
            if (peerName.equals(name)) {
                // An existing user keeps the name. Simultaneous newcomers compare IDs.
                if (joined || id.compareTo(peerId) < 0) {
                    sendPacket("TAKEN", peerId);
                } else {
                    nameTaken = true;
                }
            } else if (joined) {
                sendPacket("HELLO", peerId);
            }
            return;
        }

        if (kind.equals("HELLO") && !text.equals(id)) {
            return;
        }

        if (kind.equals("LEAVE")) {
            Peer removed = users.remove(peerId);
            if (removed != null) {
                System.out.println("* " + removed.name + " left the chat");
            }
            return;
        }

        if (peerName.equals(name)) {
            // Resolve a collision if a delayed packet arrives after the startup wait.
            if (id.compareTo(peerId) < 0) {
                sendPacket("TAKEN", peerId);
            } else {
                joined = false;
                nameTaken = true;
                System.out.println("Name conflict. Restart with another name.");
            }
            return;
        }

        Peer peer = users.get(peerId);
        if (peer == null) {
            peer = new Peer(peerName, endpoint);
            users.put(peerId, peer);
            System.out.println("* " + peerName + " joined the chat");
        }
        peer.lastSeen = System.nanoTime();
        peer.endpoint = endpoint;

        if (kind.equals("TEXT")) {
            System.out.println("[general] " + peerName + ": " + text);
        } else if (kind.equals("PRIVATE")) {
            System.out.println("[private] " + peerName + ": " + text);
        }
    }

    private synchronized void updateUsers() throws IOException {
        long now = System.nanoTime();
        if (joined && now - lastHeartbeat >= 5_000_000_000L) {
            sendPacket("HEARTBEAT", "");
            lastHeartbeat = now;
        }

        Iterator<Map.Entry<String, Peer>> iterator = users.entrySet().iterator();
        while (iterator.hasNext()) {
            Peer peer = iterator.next().getValue();
            if (now - peer.lastSeen >= 15_000_000_000L) {
                iterator.remove();
                System.out.println("* " + peer.name + " left the chat (timeout)");
            }
        }
    }

    private synchronized void writeLog(String action, DatagramPacket packet, String kind)
            throws IOException {
        log.write(LocalDateTime.now() + " " + action
                + " " + packet.getAddress().getHostAddress() + ":" + packet.getPort()
                + " " + kind + " " + packet.getLength() + " bytes");
        log.newLine();
        log.flush();
    }

    @Override
    public void close() throws IOException {
        try {
            synchronized (this) {
                if (joined && !socket.isClosed()) {
                    sendPacket("LEAVE", "");
                    joined = false;
                }
            }
        } finally {
            socket.close();
            privateSocket.close();
            try {
                receiver.join();
                privateReceiver.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            synchronized (this) {
                log.close();
            }
        }
    }
}