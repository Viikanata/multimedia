import java.io.*;
import java.net.*;
import java.util.*;
import java.util.logging.*;

public class LoadBalancer {
    private static final int PORT = 8080; // Η κεντρική πόρτα εισόδου των Clients
    private static final List<Integer> SERVER_PORTS = Arrays.asList(8081, 8082); // Οι διαθέσιμοι Streaming Servers
    private static int currentIndex = 0;
    private static final Logger logger = Logger.getLogger(LoadBalancer.class.getName());

    public static void main(String[] args) {
        setupLogger();
        logger.info("[LOAD BALANCER] Εκκίνηση Load Balancer στην πόρτα " + PORT + "...");

        try (ServerSocket serverSocket = new ServerSocket(PORT)) {
            while (true) {
                Socket clientSocket = serverSocket.accept();
                logger.info("[LOAD BALANCER] Νέα σύνδεση από Client: " + clientSocket.getInetAddress());

                // Επιλογή Server με τον αλγόριθμο Round-Robin
                int targetPort = getNextServerPort();
                logger.info("[LOAD BALANCER] Ανακατεύθυνση Client στον Streaming Server της πόρτας: " + targetPort);

                // Αποστολή των στοιχείων του Server στον Client
                PrintWriter out = new PrintWriter(clientSocket.getOutputStream(), true);
                out.println("127.0.0.1," + targetPort);
                clientSocket.close();
            }
        } catch (IOException e) {
            logger.log(Level.SEVERE, "[LOAD BALANCER] Σφάλμα λειτουργίας: " + e.getMessage(), e);
        }
    }

    private static synchronized int getNextServerPort() {
        int port = SERVER_PORTS.get(currentIndex);
        currentIndex = (currentIndex + 1) % SERVER_PORTS.size();
        return port;
    }

    private static void setupLogger() {
        LogManager.getLogManager().reset();
        Logger rootLogger = Logger.getLogger("");
        ConsoleHandler handler = new ConsoleHandler();
        handler.setFormatter(new SimpleFormatter() {
            @Override
            public synchronized String format(LogRecord record) {
                return String.format("[%s] %s%n", record.getLevel(), record.getMessage());
            }
        });
        rootLogger.addHandler(handler);
    }
}