package org.example;

//TIP To <b>Run</b> code, press <shortcut actionId="Run"/> or
// click the <icon src="AllIcons.Actions.Execute"/> icon in the gutter.
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Scanner;

public class Main {
    public static void main(String[] args) {
        if (args.length < 2 || args.length > 3) {
            System.out.println("Usage: java Main <name> <port> [network-card-IP]");
            return;
        }

        String name = args[0];
        if (name.isBlank() || name.length() > 32 || name.contains("\t")
                || name.contains("\n") || name.contains("\r")) {
            System.out.println("Use a name from 1 to 32 characters without tabs or line breaks.");
            return;
        }

        try {
            int port = Integer.parseInt(args[1]);
            if (port < 1 || port > 65535) {
                System.out.println("Port must be from 1 to 65535.");
                return;
            }

            InetAddress localIp = InetAddress.getLocalHost();
            if (args.length == 3) {
                localIp = InetAddress.getByName(args[2]);
            }
            NetworkInterface network = NetworkInterface.getByInetAddress(localIp);
            if (network == null || !network.isUp()) {
                System.out.println("No active network card with this IP.");
                return;
            }

            try (Chat chat = new Chat(name, port, network);
                 Scanner scanner = new Scanner(System.in)) {
                if (!chat.start()) {
                    return;
                }

                System.out.println("Name: " + name + ", port: " + port);
                System.out.println("Network card: " + network.getName());
                System.out.println("Type a message, /users or /quit. Log: " + chat.getLogFile());

                while (scanner.hasNextLine()) {
                    String text = scanner.nextLine();
                    if (text.equals("/quit")) {
                        break;
                    }
                    if (text.equals("/users")) {
                        chat.showUsers();
                    } else if (text.startsWith("/")) {
                        System.out.println("Available commands: /users, /quit");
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

