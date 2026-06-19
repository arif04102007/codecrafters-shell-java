import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Scanner;

public class Main {
    private static final List<String> BUILTINS = Arrays.asList("echo", "exit", "type", "pwd", "cd");
    private static String currentDir = System.getProperty("user.dir");

    public static void main(String[] argv) throws Exception {
        Scanner scanner = new Scanner(System.in);
        
        while (true) {
            System.out.print("$ ");
            String input = scanner.nextLine();
            
            if (input.trim().isEmpty()) {
                continue;
            }
            
            List<String> tokens = parseInput(input);
            if (tokens.isEmpty()) {
                continue;
            }
            
            String command = tokens.get(0);
            List<String> cmdArgs = tokens.subList(1, tokens.size());
            
            if (command.equals("exit")) {
                System.exit(0);
            }
            
            if (command.equals("echo")) {
                System.out.println(String.join(" ", cmdArgs));
                continue;
            }
            
            if (command.equals("pwd")) {
                System.out.println(currentDir);
                continue;
            }
            
            if (command.equals("cd")) {
                String arg = cmdArgs.isEmpty() ? "" : cmdArgs.get(0);
                handleCd(arg);
                continue;
            }
            
            if (command.equals("type")) {
                String arg = cmdArgs.isEmpty() ? "" : cmdArgs.get(0);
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
            
            String path = findExecutable(command);
            if (path != null) {
                runProgram(command, tokens);
            } else {
                System.out.println(command + ": command not found");
            }
        }
    }
    
    // Tokenizes a command line, handling single/double quotes and backslash escaping.
    private static List<String> parseInput(String input) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingleQuotes = false;
        boolean inDoubleQuotes = false;
        boolean tokenStarted = false;
        
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            
            if (inSingleQuotes) {
                if (c == '\'') {
                    inSingleQuotes = false;
                } else {
                    current.append(c);
                }
            } else if (inDoubleQuotes) {
                if (c == '"') {
                    inDoubleQuotes = false;
                } else if (c == '\\' && i + 1 < input.length() &&
                           (input.charAt(i + 1) == '"' || input.charAt(i + 1) == '\\' ||
                            input.charAt(i + 1) == '$' || input.charAt(i + 1) == '`')) {
                    // Backslash only escapes these specific characters inside double quotes.
                    current.append(input.charAt(i + 1));
                    i++;
                } else {
                    current.append(c);
                }
            } else {
                if (c == '\\') {
                    // Outside quotes: backslash escapes the very next character literally.
                    if (i + 1 < input.length()) {
                        current.append(input.charAt(i + 1));
                        i++;
                    }
                    tokenStarted = true;
                } else if (c == '\'') {
                    inSingleQuotes = true;
                    tokenStarted = true;
                } else if (c == '"') {
                    inDoubleQuotes = true;
                    tokenStarted = true;
                } else if (c == ' ' || c == '\t') {
                    if (tokenStarted) {
                        tokens.add(current.toString());
                        current.setLength(0);
                        tokenStarted = false;
                    }
                } else {
                    current.append(c);
                    tokenStarted = true;
                }
            }
        }
        
        if (tokenStarted) {
            tokens.add(current.toString());
        }
        
        return tokens;
    }
    
    private static void handleCd(String targetPath) {
        if (targetPath.isEmpty()) {
            return;
        }
        
        if (targetPath.equals("~")) {
            String home = System.getenv("HOME");
            if (home != null) {
                targetPath = home;
            }
        } else if (targetPath.startsWith("~/")) {
            String home = System.getenv("HOME");
            if (home != null) {
                targetPath = home + targetPath.substring(1);
            }
        }
        
        File target;
        if (targetPath.startsWith("/")) {
            target = new File(targetPath);
        } else {
            target = new File(currentDir, targetPath);
        }
        
        if (target.isDirectory()) {
            try {
                currentDir = target.getCanonicalPath();
            } catch (Exception e) {
                currentDir = target.getAbsolutePath();
            }
        } else {
            System.out.println("cd: " + targetPath + ": No such file or directory");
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
    
    private static void runProgram(String command, List<String> tokens) {
        try {
            List<String> commandList = new ArrayList<>(tokens);
            ProcessBuilder builder = new ProcessBuilder(commandList);
            builder.directory(new File(currentDir));
            builder.inheritIO();
            Process process = builder.start();
            process.waitFor();
        } catch (Exception e) {
            System.out.println(command + ": command not found");
        }
    }
}