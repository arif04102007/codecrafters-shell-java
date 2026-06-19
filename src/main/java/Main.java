import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintStream;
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
            
            // Extract redirection targets, if present.
            String stdoutFile = null;
            String stderrFile = null;
            List<String> cleanTokens = new ArrayList<>();
            for (int i = 0; i < tokens.size(); i++) {
                String t = tokens.get(i);
                if ((t.equals(">") || t.equals("1>")) && i + 1 < tokens.size()) {
                    stdoutFile = tokens.get(i + 1);
                    i++;
                } else if (t.equals("2>") && i + 1 < tokens.size()) {
                    stderrFile = tokens.get(i + 1);
                    i++;
                } else {
                    cleanTokens.add(t);
                }
            }
            tokens = cleanTokens;
            
            if (tokens.isEmpty()) {
                continue;
            }
            
            String command = tokens.get(0);
            List<String> cmdArgs = tokens.subList(1, tokens.size());
            
            File outFile = (stdoutFile != null) ? resolvePath(stdoutFile) : null;
            File errFile = (stderrFile != null) ? resolvePath(stderrFile) : null;
            
            if (command.equals("exit")) {
                System.exit(0);
            }
            
            if (BUILTINS.contains(command)) {
                runBuiltin(command, cmdArgs, outFile, errFile);
                continue;
            }
            
            String path = findExecutable(command);
            if (path != null) {
                runProgram(command, tokens, outFile, errFile);
            } else {
                System.out.println(command + ": command not found");
            }
        }
    }
    
    private static void runBuiltin(String command, List<String> cmdArgs, File outFile, File errFile) {
        PrintStream originalOut = System.out;
        PrintStream originalErr = System.err;
        PrintStream redirectedOut = null;
        PrintStream redirectedErr = null;
        
        try {
            if (outFile != null) {
                redirectedOut = new PrintStream(new FileOutputStream(outFile));
                System.setOut(redirectedOut);
            }
            if (errFile != null) {
                redirectedErr = new PrintStream(new FileOutputStream(errFile));
                System.setErr(redirectedErr);
            }
            
            switch (command) {
                case "echo":
                    System.out.println(String.join(" ", cmdArgs));
                    break;
                case "pwd":
                    System.out.println(currentDir);
                    break;
                case "cd":
                    handleCd(cmdArgs.isEmpty() ? "" : cmdArgs.get(0));
                    break;
                case "type":
                    String arg = cmdArgs.isEmpty() ? "" : cmdArgs.get(0);
                    if (BUILTINS.contains(arg) || arg.equals("exit")) {
                        System.out.println(arg + " is a shell builtin");
                    } else {
                        String execPath = findExecutable(arg);
                        if (execPath != null) {
                            System.out.println(arg + " is " + execPath);
                        } else {
                            System.out.println(arg + ": not found");
                        }
                    }
                    break;
            }
        } catch (Exception e) {
            System.err.println("Error: " + e.getMessage());
        } finally {
            if (redirectedOut != null) {
                System.setOut(originalOut);
                redirectedOut.close();
            }
            if (redirectedErr != null) {
                System.setErr(originalErr);
                redirectedErr.close();
            }
        }
    }
    
    private static File resolvePath(String path) {
        if (path.startsWith("/")) {
            return new File(path);
        }
        return new File(currentDir, path);
    }
    
    // Tokenizes a command line, handling quotes, backslash escaping, and redirection operators.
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
                    current.append(input.charAt(i + 1));
                    i++;
                } else {
                    current.append(c);
                }
            } else {
                if (c == '\\') {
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
                } else if (c == '>') {
                    if (tokenStarted) {
                        tokens.add(current.toString());
                        current.setLength(0);
                        tokenStarted = false;
                    }
                    tokens.add(">");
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
        
        // Merge a standalone "1" or "2" immediately before ">" into "1>" / "2>".
        List<String> merged = new ArrayList<>();
        for (String t : tokens) {
            if (t.equals(">") && !merged.isEmpty() &&
                (merged.get(merged.size() - 1).equals("1") || merged.get(merged.size() - 1).equals("2"))) {
                String fd = merged.get(merged.size() - 1);
                merged.set(merged.size() - 1, fd + ">");
            } else {
                merged.add(t);
            }
        }
        
        return merged;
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
    
    private static void runProgram(String command, List<String> tokens, File outFile, File errFile) {
        try {
            List<String> commandList = new ArrayList<>(tokens);
            ProcessBuilder builder = new ProcessBuilder(commandList);
            builder.directory(new File(currentDir));
            
            builder.redirectOutput(outFile != null ? ProcessBuilder.Redirect.to(outFile) : ProcessBuilder.Redirect.INHERIT);
            builder.redirectError(errFile != null ? ProcessBuilder.Redirect.to(errFile) : ProcessBuilder.Redirect.INHERIT);
            builder.redirectInput(ProcessBuilder.Redirect.INHERIT);
            
            Process process = builder.start();
            process.waitFor();
        } catch (Exception e) {
            System.out.println(command + ": command not found");
        }
    }
}