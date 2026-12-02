import java.io.*;
import java.net.*;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import static java.lang.foreign.ValueLayout.*;

public class Client {
    private static final boolean WINDOWS = System.getProperty("os.name").startsWith("Windows");

    private Socket socket = null;
    private DataInputStream in = null;
    private DataOutputStream out = null;
    private BufferedReader input = new BufferedReader(new InputStreamReader(System.in));
    private int savedMode; // Windows console mode to restore
    private volatile boolean quitting = false; // set when the user types Over

    // Windows console mode flags
    private static final int PROCESSED_INPUT = 0x1;
    private static final int LINE_INPUT = 0x2;
    private static final int ECHO_INPUT = 0x4;
    private static final int COOKED = PROCESSED_INPUT | LINE_INPUT | ECHO_INPUT;
    private static final int DEFAULT_MODE = 0x1F7; // normal Windows console input mode

    public Client(String address, int port) {
        // Make sure echo and line input are on, in case a previous run left them off
        if (WINDOWS) {
            windowsConsoleMode(windowsConsoleMode(-1) | COOKED);
        }

        try {
            socket = new Socket(address, port);
            in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            out = new DataOutputStream(socket.getOutputStream());
        } catch (UnknownHostException e) {
            System.out.println("Could not find server");
            return;
        } catch (IOException i) {
            System.out.println(i);
            return;
        }

        try {
            System.out.println("Welcome to Computer Science Department");
            System.out.println();
            System.out.println();

            boolean loggedIn = false;

            for (int attempt = 1; attempt <= 3 && !loggedIn; attempt++) {
                out.writeUTF(readLogin());
                out.writeUTF(readPassword());

                String msg1 = in.readUTF();
                String msg2 = in.readUTF();
                System.out.println(msg1);
                System.out.println(msg2);

                loggedIn = msg1.startsWith("Welcome");
            }

            if (loggedIn) {
                // Listener thread prints everything the server sends (menu, confirmations, broadcasts)
                Thread listener = new Thread(this::listen);
                listener.setDaemon(true);
                listener.start();

                // Main thread sends orders: "<item-id> <#-of-orders> <Uid>", then "pay" or "cancel"
                String line = "";
                while (!line.equals("Over")) {
                    line = input.readLine();
                    if (line == null) line = "Over";
                    line = line.trim();
                    if (line.equals("Over")) quitting = true;
                    out.writeUTF(line);
                }
                listener.join(2000);
            }
        } catch (IOException | InterruptedException i) {
            System.out.println(i);
        }

        try {
            in.close();
            out.close();
            socket.close();
        } catch (IOException i) {
            System.out.println(i);
        }
    }

    // Runs on its own thread: prints server messages, exits on a shutdown broadcast
    private void listen() {
        try {
            while (true) {
                String msg = in.readUTF();
                System.out.println(msg);
                if (msg.startsWith("SHUTDOWN")) {
                    System.out.println("Server closed the connection.");
                    socket.close();
                    System.exit(0);
                }
            }
        } catch (IOException e) {
            if (!quitting) {
                System.out.println("Connection to server lost.");
                System.exit(0);
            }
        }
    }

    private String readLogin() throws IOException {
        System.out.print("Login: ");
        String user = input.readLine();
        while (user.length() > 8) {
            System.out.println("User name can be up to eight characters");
            System.out.print("Login: ");
            user = input.readLine();
        }
        return user;
    }

    // Reads one key at a time and prints * for each
    private String readPassword() throws IOException {
        System.out.print("Passwd: ");
        System.out.flush();

        StringBuilder pass = new StringBuilder();
        setRawMode(true);
        try {
            while (true) {
                int c = System.in.read();
                if (c == -1 || c == '\r' || c == '\n') {
                    break;
                }
                if (c == 8 || c == 127) { // Backspace
                    if (pass.length() > 0) {
                        pass.deleteCharAt(pass.length() - 1);
                        System.out.print("\b \b");
                    }
                } else {
                    pass.append((char) c);
                    System.out.print('*');
                }
                System.out.flush();
            }
        } finally {
            setRawMode(false);
        }
        System.out.println();
        return pass.toString();
    }

    // Turns off line buffering and echo so keys arrive one at a time
    private void setRawMode(boolean raw) throws IOException {
        if (WINDOWS) {
            if (raw) {
                savedMode = windowsConsoleMode(-1) | COOKED;
                windowsConsoleMode(savedMode & ~(LINE_INPUT | ECHO_INPUT));
            } else {
                windowsConsoleMode(savedMode);
            }
            return;
        }
        String cmd = raw ? "stty -icanon -echo min 1 < /dev/tty" : "stty icanon echo < /dev/tty";
        try {
            new ProcessBuilder("sh", "-c", cmd).inheritIO().start().waitFor();
        } catch (InterruptedException e) {
            throw new IOException(e);
        }
    }

    // Windows: reads the console mode, sets it to newMode (skip if -1), returns the old mode
    private int windowsConsoleMode(int newMode) {
        try (Arena arena = Arena.ofConfined()) {
            Linker linker = Linker.nativeLinker();
            SymbolLookup kernel32 = SymbolLookup.libraryLookup("kernel32", arena);

            MethodHandle getStdHandle = linker.downcallHandle(
                kernel32.find("GetStdHandle").orElseThrow(),
                FunctionDescriptor.of(ADDRESS, JAVA_INT));
            MethodHandle getConsoleMode = linker.downcallHandle(
                kernel32.find("GetConsoleMode").orElseThrow(),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
            MethodHandle setConsoleMode = linker.downcallHandle(
                kernel32.find("SetConsoleMode").orElseThrow(),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));

            MemorySegment handle = (MemorySegment) getStdHandle.invokeExact(-10); // STD_INPUT_HANDLE

            MemorySegment mode = arena.allocate(JAVA_INT);
            int ok = (int) getConsoleMode.invokeExact(handle, mode);
            int oldMode = (ok != 0) ? mode.get(JAVA_INT, 0) : DEFAULT_MODE;

            if (newMode >= 0) {
                ok = (int) setConsoleMode.invokeExact(handle, newMode);
            }
            return oldMode;
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void main(String args[]) {
        String address = args.length > 0 ? args[0] : "127.0.0.1";
        new Client(address, 5001);
    }
}