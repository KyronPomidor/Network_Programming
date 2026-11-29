package org.example;

public class Peer {
    public String name;
    public String endpoint;
    public long lastSeen;

    public Peer(String name, String endpoint) {
        this.name = name;
        this.endpoint = endpoint;
        lastSeen = System.nanoTime();
    }
}

