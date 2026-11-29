package org.example;

import java.net.InetSocketAddress;

public class Peer {
    public String name;
    public InetSocketAddress endpoint;
    public long lastSeen;

    public Peer(String name, InetSocketAddress endpoint) {
        this.name = name;
        this.endpoint = endpoint;
        lastSeen = System.nanoTime();
    }
}