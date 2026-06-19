import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.Scanner;

public class Main {
    private static final List<String> BUILTINS = Arrays.asList("echo", "exit", "type");

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);
        
        while (true) {
            System.out.print("$ ");
            String input = scanner.nextLine().trim();
            
            if (input.equals("exit 0") || input.equals("exit")) {
                System.exit(0);
            }
            
            if (input.equals("echo") || input.startsWith("echo ")) {
                String output = input.length() > 4 ? input.substring(5) : "";
                System.out.println(output);
                continue;
            }
            
            if (input.equals("type") || input.startsWith("type ")) {
                String arg = input.length() > 4 ? input.substring(5).trim() : "";
                if (BUILTINS.contains(arg)) {
                    System.out.println(arg + " is a shell builtin");
                } else {
                    String path = findExecutable(arg);
                    if (path != null) {
                        System.out.println(arg + " is " + path);
                    } else {
                        System.out.println(arg + ": not found");
                    }
                }
                continue;
            }
            
            System.out.println(input + ": command not found");
        }
    }
    
    private static String findExecutable(String command) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null) {
            return null;
        }
        
        String[] dirs = pathEnv.split(File.pathSeparator);
        for (String dir : dirs) {
            File file = new File(dir, command);
            if (file.isFile() && file.canExecute()) {
                return file.getPath();
            }
        }
        
        return null;
    }
}