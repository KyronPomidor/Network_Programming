package org.example;

//TIP To <b>Run</b> code, press <shortcut actionId="Run"/> or
// click the <icon src="AllIcons.Actions.Execute"/> icon in the gutter.
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Scanner;

public class Main {
    public static void main(String[] args) {
        if (args.length < 3 || args.length > 4) {
            System.out.println("Usage: java Main <name> <port> <passphrase> [network-card-IP]");
            return;
        }

        String name = args[0];
        if (name.isBlank() || name.length() > 32 || name.contains(" ")
                || name.contains("\t")
                || name.contains("\n") || name.contains("\r")) {
            System.out.println("Use a name from 1 to 32 characters without spaces, tabs or line breaks.");
            return;
        }

        String passphrase = args[2];
        if (passphrase.isBlank()) {
            System.out.println("The passphrase cannot be empty.");
            return;
        }

        try {
            int port = Integer.parseInt(args[1]);
            if (port < 1 || port > 65535) {
                System.out.println("Port must be from 1 to 65535.");
                return;
            }

            InetAddress localIp = InetAddress.getLocalHost();
            if (args.length == 4) {
                localIp = InetAddress.getByName(args[3]);
            }
            NetworkInterface network = NetworkInterface.getByInetAddress(localIp);
            if (network == null || !network.isUp()) {
                System.out.println("No active network card with this IP.");
                return;
            }

            try (Chat chat = new Chat(name, port, network, passphrase);
                 Scanner scanner = new Scanner(System.in)) {
                if (!chat.start()) {
                    return;
                }

                System.out.println("Name: " + name + ", port: " + port);
                System.out.println("Network card: " + network.getName());
                System.out.println("Type a message, /msg name text, /users or /quit. Log: " + chat.getLogFile());

                while (scanner.hasNextLine()) {
                    String text = scanner.nextLine();
                    if (text.equals("/quit")) {
                        break;
                    }
                    if (text.equals("/users")) {
                        chat.showUsers();
                    } else if (text.equals("/msg") || text.startsWith("/msg ")) {
                        String[] parts = text.split(" ", 3);
                        if (parts.length < 3 || parts[2].isBlank()) {
                            System.out.println("Usage: /msg name text");
                        } else {
                            chat.sendPrivate(parts[1], parts[2]);
                        }
                    } else if (text.startsWith("/")) {
                        System.out.println("Available commands: /msg, /users, /quit");
                    } else if (!text.isBlank()) {
                        chat.send(text);
                    }
                }
            }
        } catch (Exception e) {
            System.out.println("Error: " + e.getMessage());
        }
    }
}