import java.io.*;
import java.net.*;
import java.util.*;
import java.util.logging.*;

public class StreamingServer {
    private static int port = 8081; // Προεπιλεγμένη πόρτα (μπορεί να αλλάξει από τα arguments)
    private static final String VIDEO_DIR = "videos";
    private static final Logger logger = Logger.getLogger(StreamingServer.class.getName());

    public static void main(String[] args) {
        if (args.length > 0) {
            try {
                port = Integer.parseInt(args[0]);
            } catch (NumberFormatException e) {
                logger.warning("Μη έγκυρη πόρτα. Χρήση προεπιλεγμένης: " + port);
            }
        }

        setupLogger();
        logger.info("=== [SERVER PORT " + port + "] Εκκίνηση Streaming Server ===");
        
        File dir = new File(VIDEO_DIR);
        if (!dir.exists()) {
            dir.mkdir();
        }

        autoTranscodeCheck();

        // Πολυνηματική εξυπηρέτηση Clients
        try (ServerSocket serverSocket = new ServerSocket(port)) {
            logger.info("Ο Server ακούει στην πόρτα: " + port + "...");
            while (true) {
                Socket clientSocket = serverSocket.accept();
                logger.info("Νέος Client συνδέθηκε στην πόρτα " + port);
                new Thread(new AdvancedClientHandler(clientSocket)).start();
            }
        } catch (IOException e) {
            logger.log(Level.SEVERE, "Σφάλμα Server: " + e.getMessage(), e);
        }
    }

    private static void setupLogger() {
        LogManager.getLogManager().reset();
        Logger rootLogger = Logger.getLogger("");
        ConsoleHandler handler = new ConsoleHandler();
        handler.setFormatter(new SimpleFormatter() {
            @Override
            public synchronized String format(LogRecord record) {
                return String.format("[%s] [Server-" + port + "] %s%n", record.getLevel(), record.getMessage());
            }
        });
        rootLogger.addHandler(handler);
    }

    private static void autoTranscodeCheck() {
        File dir = new File(VIDEO_DIR);
        File[] files = dir.listFiles();
        if (files == null || files.length == 0) return;

        Map<String, Integer> movieMaxRes = new HashMap<>();
        Map<String, String> movieSourceFile = new HashMap<>();
        String[] validFormats = {".mp4", ".avi", ".mkv"};
        String[] resolutions = {"240p", "360p", "480p", "720p", "1080p"};
        int[] heights = {240, 360, 480, 720, 1080};

        for (File file : files) {
            String name = file.getName();
            int lastDash = name.lastIndexOf('-');
            int lastDot = name.lastIndexOf('.');
            if (lastDash != -1 && lastDot != -1 && lastDash < lastDot) {
                String baseName = name.substring(0, lastDash);
                String resStr = name.substring(lastDash + 1, lastDot);
                if (resStr.endsWith("p")) {
                    try {
                        int resHeight = Integer.parseInt(resStr.replace("p", ""));
                        if (!movieMaxRes.containsKey(baseName) || resHeight > movieMaxRes.get(baseName)) {
                            movieMaxRes.put(baseName, resHeight);
                            movieSourceFile.put(baseName, name);
                        }
                    } catch (NumberFormatException ignored) {}
                }
            }
        }

        for (String baseName : movieMaxRes.keySet()) {
            int maxResolution = movieMaxRes.get(baseName);
            String sourceFile = movieSourceFile.get(baseName);

            for (int i = 0; i < resolutions.length; i++) {
                if (heights[i] > maxResolution) continue;
                for (String format : validFormats) {
                    String targetName = baseName + "-" + resolutions[i] + format;
                    File targetFile = new File(VIDEO_DIR + "/" + targetName);
                    if (!targetFile.exists()) {
                        try {
                            ProcessBuilder pb = new ProcessBuilder(
                                "ffmpeg", "-y", "-i", VIDEO_DIR + "/" + sourceFile,
                                "-vf", "scale=-2:" + heights[i], VIDEO_DIR + "/" + targetName
                            );
                            pb.start().waitFor();
                        } catch (Exception e) {
                            logger.severe("Σφάλμα transcoding: " + targetName);
                        }
                    }
                }
            }
        }
    }
}

class AdvancedClientHandler implements Runnable {
    private Socket socket;
    private static final String VIDEO_DIR = "videos";
    private static final Logger logger = Logger.getLogger(AdvancedClientHandler.class.getName());
    private Process ffmpegProcess = null;
    private String currentMovieBaseName = "";
    private String currentFormat = "";

    public AdvancedClientHandler(Socket socket) {
        this.socket = socket;
    }

    @Override
    public void run() {
        try (
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream()));
            PrintWriter out = new PrintWriter(socket.getOutputStream(), true)
        ) {
            String clientData = in.readLine();
            if (clientData == null) return;

            String[] parts = clientData.split(",");
            double speedMbps = Double.parseDouble(parts[0]);
            String requestedFormat = this.currentFormat = parts[1];

            File dir = new File(VIDEO_DIR);
            File[] files = dir.listFiles();
            List<String> allowedVideos = new ArrayList<>();

            if (files != null) {
                for (File f : files) {
                    String name = f.getName();
                    if (name.endsWith(requestedFormat)) {
                        boolean isAllowed = false;
                        if (name.contains("-240p") && speedMbps >= 0.3) isAllowed = true;
                        else if (name.contains("-360p") && speedMbps >= 0.4) isAllowed = true;
                        else if (name.contains("-480p") && speedMbps >= 0.5) isAllowed = true;
                        else if (name.contains("-720p") && speedMbps >= 1.5) isAllowed = true;
                        else if (name.contains("-1080p") && speedMbps >= 3.0) isAllowed = true;
                        if (isAllowed) allowedVideos.add(name);
                    }
                }
            }

            out.println(allowedVideos.size());
            for (String videoName : allowedVideos) {
                out.println(videoName);
            }

            String selectionData = in.readLine();
            if (selectionData != null) {
                String[] selParts = selectionData.split(",");
                String selectedVideo = selParts[0];
                String protocol = selParts[1];

                int dashIndex = selectedVideo.lastIndexOf('-');
                this.currentMovieBaseName = selectedVideo.substring(0, dashIndex);

                logger.info("Έναρξη Streaming -> " + selectedVideo + " μέσω " + protocol);
                startStream(selectedVideo, protocol);

                // Ακρόαση για δυναμικές εντολές αλλαγής ποιότητας (Adaptive Streaming)
                String liveCommand;
                while ((liveCommand = in.readLine()) != null) {
                    if (liveCommand.startsWith("SWITCH")) {
                        String newResolution = liveCommand.split(",")[1];
                        String newFileName = currentMovieBaseName + "-" + newResolution + currentFormat;
                        logger.info("[ADAPTIVE] Αλλαγή ποιότητας mid-stream στο αρχείο: " + newFileName);
                        
                        // Κλείσιμο προηγούμενης ροής και άμεση εκκίνηση νέας
                        if (ffmpegProcess != null) {
                            ffmpegProcess.destroy();
                        }
                        startStream(newFileName, protocol);
                    }
                }
            }
        } catch (IOException e) {
            logger.warning("Ο Client αποσυνδέθηκε. Τερματισμός ροής.");
        } finally {
            if (ffmpegProcess != null) ffmpegProcess.destroy();
        }
    }

    private void startStream(String fileName, String protocol) {
        try {
            ProcessBuilder pb;
            if (protocol.equalsIgnoreCase("TCP")) {
                pb = new ProcessBuilder("ffmpeg", "-re", "-i", VIDEO_DIR + "/" + fileName, "-f", "mpegts", "tcp://127.0.0.1:1234?listen");
            } else if (protocol.equalsIgnoreCase("RTP/UDP")) {
                pb = new ProcessBuilder("ffmpeg", "-re", "-i", VIDEO_DIR + "/" + fileName, "-f", "rtp_mpegts", "rtp://127.0.0.1:1234");
            } else {
                pb = new ProcessBuilder("ffmpeg", "-re", "-i", VIDEO_DIR + "/" + fileName, "-f", "mpegts", "udp://127.0.0.1:1234?pkt_size=1316");
            }
            ffmpegProcess = pb.start();
        } catch (Exception e) {
            logger.severe("Σφάλμα FFMPEG Stream: " + e.getMessage());
        }
    }
}