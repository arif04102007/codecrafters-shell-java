import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Scanner;

public class Main {
    private static final List<String> BUILTINS = Arrays.asList("echo", "exit", "type", "pwd", "cd", "jobs");
    private static String currentDir = System.getProperty("user.dir");

    private static final Map<Integer, Job> jobs = new LinkedHashMap<>();

    private static class Job {
        Process process;
        String commandLine;

        Job(Process process, String commandLine) {
            this.process = process;
            this.commandLine = commandLine;
        }
    }

    public static void main(String[] argv) throws Exception {
        Scanner scanner = new Scanner(System.in);

        while (true) {
            reapCompletedJobs();
            System.out.print("$ ");
            System.out.flush();

            String input = scanner.nextLine();

            if (input.trim().isEmpty()) {
                continue;
            }

            // Pipeline detection: | outside quotes
            if (hasPipeOutsideQuotes(input)) {
                runPipeline(input);
                continue;
            }

            List<String> tokens = parseInput(input);
            if (tokens.isEmpty()) {
                continue;
            }

            boolean background = false;
            if (!tokens.isEmpty() && tokens.get(tokens.size() - 1).equals("&")) {
                background = true;
                tokens = tokens.subList(0, tokens.size() - 1);
            }

            if (tokens.isEmpty()) {
                continue;
            }

            String stdoutFile = null;
            String stderrFile = null;
            boolean appendOut = false;
            boolean appendErr = false;
            List<String> cleanTokens = new ArrayList<>();
            for (int i = 0; i < tokens.size(); i++) {
                String t = tokens.get(i);
                if ((t.equals(">") || t.equals("1>")) && i + 1 < tokens.size()) {
                    stdoutFile = tokens.get(i + 1);
                    appendOut = false;
                    i++;
                } else if ((t.equals(">>") || t.equals("1>>")) && i + 1 < tokens.size()) {
                    stdoutFile = tokens.get(i + 1);
                    appendOut = true;
                    i++;
                } else if (t.equals("2>") && i + 1 < tokens.size()) {
                    stderrFile = tokens.get(i + 1);
                    appendErr = false;
                    i++;
                } else if (t.equals("2>>") && i + 1 < tokens.size()) {
                    stderrFile = tokens.get(i + 1);
                    appendErr = true;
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

            ensureParentDir(outFile);
            ensureParentDir(errFile);

            if (command.equals("exit")) {
                System.exit(0);
            }

            if (BUILTINS.contains(command)) {
                runBuiltin(command, cmdArgs, outFile, appendOut, errFile, appendErr);
                continue;
            }

            String path = findExecutable(command);
            if (path != null) {
                String displayCmd = String.join(" ", tokens);
                runProgram(command, tokens, outFile, appendOut, errFile, appendErr, background, displayCmd);
            } else {
                System.out.println(command + ": command not found");
            }
        }
    }

    // Detect | outside of single or double quotes
    private static boolean hasPipeOutsideQuotes(String input) {
        boolean inSingle = false, inDouble = false;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == '\'' && !inDouble) inSingle = !inSingle;
            else if (c == '"' && !inSingle) inDouble = !inDouble;
            else if (c == '|' && !inSingle && !inDouble) return true;
        }
        return false;
    }

    // Split on | outside quotes
    private static List<String> splitOnPipe(String input) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingle = false, inDouble = false;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == '\'' && !inDouble) { inSingle = !inSingle; current.append(c); }
            else if (c == '"' && !inSingle) { inDouble = !inDouble; current.append(c); }
            else if (c == '|' && !inSingle && !inDouble) {
                parts.add(current.toString().trim());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        parts.add(current.toString().trim());
        return parts;
    }

    private static void runPipeline(String input) {
        List<String> parts = splitOnPipe(input);
        if (parts.size() < 2) return;

        try {
            List<ProcessBuilder> builders = new ArrayList<>();
            for (String part : parts) {
                List<String> tokens = parseInput(part.trim());
                if (tokens.isEmpty()) return;
                ProcessBuilder pb = new ProcessBuilder(tokens);
                pb.directory(new File(currentDir));
                pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                builders.add(pb);
            }

            // First gets stdin from terminal, last sends stdout to terminal
            builders.get(0).redirectInput(ProcessBuilder.Redirect.INHERIT);
            builders.get(builders.size() - 1).redirectOutput(ProcessBuilder.Redirect.INHERIT);

            List<Process> pipeline = ProcessBuilder.startPipeline(builders);

            for (Process p : pipeline) {
                p.waitFor();
            }
        } catch (Exception e) {
            System.out.println("pipeline error: " + e.getMessage());
        }
    }

    private static void reapCompletedJobs() {
        List<Integer> jobNumbers = new ArrayList<>(jobs.keySet());
        List<Integer> toRemove = new ArrayList<>();

        for (int jobNumber : jobNumbers) {
            if (!jobs.get(jobNumber).process.isAlive()) {
                toRemove.add(jobNumber);
            }
        }

        int lastJob = jobNumbers.isEmpty() ? -1 : jobNumbers.get(jobNumbers.size() - 1);
        int secondLast = jobNumbers.size() >= 2 ? jobNumbers.get(jobNumbers.size() - 2) : -1;

        for (int jobNumber : toRemove) {
            Job job = jobs.get(jobNumber);
            String marker;
            if (jobNumber == lastJob) marker = "+";
            else if (jobNumber == secondLast) marker = "-";
            else marker = " ";

            System.out.println("[" + jobNumber + "]" + marker + "  " + String.format("%-24s", "Done") + job.commandLine);
            jobs.remove(jobNumber);
        }
        System.out.flush();
    }

    private static void printJobs() {
        List<Integer> jobNumbers = new ArrayList<>(jobs.keySet());
        int lastJob = jobNumbers.isEmpty() ? -1 : jobNumbers.get(jobNumbers.size() - 1);
        int secondLast = jobNumbers.size() >= 2 ? jobNumbers.get(jobNumbers.size() - 2) : -1;

        List<Integer> toRemove = new ArrayList<>();

        for (int jobNumber : jobNumbers) {
            Job job = jobs.get(jobNumber);
            String marker;
            if (jobNumber == lastJob) marker = "+";
            else if (jobNumber == secondLast) marker = "-";
            else marker = " ";

            boolean done = !job.process.isAlive();
            String statusPadded = String.format("%-24s", done ? "Done" : "Running");
            String suffix = done ? "" : " &";
            System.out.println("[" + jobNumber + "]" + marker + "  " + statusPadded + job.commandLine + suffix);

            if (done) toRemove.add(jobNumber);
        }

        for (int jobNumber : toRemove) {
            jobs.remove(jobNumber);
        }
        System.out.flush();
    }

    private static void ensureParentDir(File file) {
        if (file == null) return;
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
    }

    private static void runBuiltin(String command, List<String> cmdArgs, File outFile, boolean appendOut, File errFile, boolean appendErr) {
        PrintStream originalOut = System.out;
        PrintStream originalErr = System.err;
        PrintStream redirectedOut = null;
        PrintStream redirectedErr = null;

        try {
            if (outFile != null) {
                redirectedOut = new PrintStream(new FileOutputStream(outFile, appendOut));
                System.setOut(redirectedOut);
            }
            if (errFile != null) {
                redirectedErr = new PrintStream(new FileOutputStream(errFile, appendErr));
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
                case "jobs":
                    printJobs();
                    break;
                case "type":
                    String arg = cmdArgs.isEmpty() ? "" : cmdArgs.get(0);
                    if (BUILTINS.contains(arg) || arg.equals("exit")) {
                        System.out.println(arg + " is a shell builtin");
                    } else {
                        String execPath = findExecutable(arg);
                        if (execPath != null) System.out.println(arg + " is " + execPath);
                        else System.out.println(arg + ": not found");
                    }
                    break;
            }
        } catch (Exception e) {
            System.err.println("Error: " + e.getMessage());
        } finally {
            if (redirectedOut != null) { System.setOut(originalOut); redirectedOut.close(); }
            if (redirectedErr != null) { System.setErr(originalErr); redirectedErr.close(); }
        }
    }

    private static File resolvePath(String path) {
        if (path.startsWith("/")) return new File(path);
        return new File(currentDir, path);
    }

    private static List<String> parseInput(String input) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingleQuotes = false;
        boolean inDoubleQuotes = false;
        boolean tokenStarted = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);

            if (inSingleQuotes) {
                if (c == '\'') inSingleQuotes = false;
                else current.append(c);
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
                    if (i + 1 < input.length()) { current.append(input.charAt(i + 1)); i++; }
                    tokenStarted = true;
                } else if (c == '\'') {
                    inSingleQuotes = true;
                    tokenStarted = true;
                } else if (c == '"') {
                    inDoubleQuotes = true;
                    tokenStarted = true;
                } else if (c == '>') {
                    if (tokenStarted) { tokens.add(current.toString()); current.setLength(0); tokenStarted = false; }
                    if (i + 1 < input.length() && input.charAt(i + 1) == '>') { tokens.add(">>"); i++; }
                    else tokens.add(">");
                } else if (c == '&') {
                    if (tokenStarted) { tokens.add(current.toString()); current.setLength(0); tokenStarted = false; }
                    tokens.add("&");
                } else if (c == ' ' || c == '\t') {
                    if (tokenStarted) { tokens.add(current.toString()); current.setLength(0); tokenStarted = false; }
                } else {
                    current.append(c);
                    tokenStarted = true;
                }
            }
        }

        if (tokenStarted) tokens.add(current.toString());

        List<String> merged = new ArrayList<>();
        for (String t : tokens) {
            if ((t.equals(">") || t.equals(">>")) && !merged.isEmpty() &&
                (merged.get(merged.size() - 1).equals("1") || merged.get(merged.size() - 1).equals("2"))) {
                merged.set(merged.size() - 1, merged.get(merged.size() - 1) + t);
            } else {
                merged.add(t);
            }
        }

        return merged;
    }

    private static void handleCd(String targetPath) {
        if (targetPath.isEmpty()) return;

        if (targetPath.equals("~")) {
            String home = System.getenv("HOME");
            if (home != null) targetPath = home;
        } else if (targetPath.startsWith("~/")) {
            String home = System.getenv("HOME");
            if (home != null) targetPath = home + targetPath.substring(1);
        }

        File target = targetPath.startsWith("/") ? new File(targetPath) : new File(currentDir, targetPath);

        if (target.isDirectory()) {
            try { currentDir = target.getCanonicalPath(); }
            catch (Exception e) { currentDir = target.getAbsolutePath(); }
        } else {
            System.out.println("cd: " + targetPath + ": No such file or directory");
        }
    }

    private static String findExecutable(String command) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null) return null;

        for (String dir : pathEnv.split(File.pathSeparator)) {
            File file = new File(dir, command);
            if (file.isFile() && file.canExecute()) return file.getPath();
        }
        return null;
    }

    private static void runProgram(String command, List<String> tokens, File outFile, boolean appendOut,
                                    File errFile, boolean appendErr, boolean background, String displayCmd) {
        try {
            ProcessBuilder builder = new ProcessBuilder(new ArrayList<>(tokens));
            builder.directory(new File(currentDir));

            if (outFile != null) builder.redirectOutput(appendOut ? ProcessBuilder.Redirect.appendTo(outFile) : ProcessBuilder.Redirect.to(outFile));
            else builder.redirectOutput(ProcessBuilder.Redirect.INHERIT);

            if (errFile != null) builder.redirectError(appendErr ? ProcessBuilder.Redirect.appendTo(errFile) : ProcessBuilder.Redirect.to(errFile));
            else builder.redirectError(ProcessBuilder.Redirect.INHERIT);

            builder.redirectInput(ProcessBuilder.Redirect.INHERIT);

            Process process = builder.start();

            if (background) {
                int jobNumber = jobs.isEmpty() ? 1 : jobs.keySet().stream().max(Integer::compareTo).get() + 1;
                jobs.put(jobNumber, new Job(process, displayCmd));
                System.out.println("[" + jobNumber + "] " + process.pid());
                System.out.flush();
            } else {
                process.waitFor();
            }
        } catch (Exception e) {
            System.out.println(command + ": command not found");
        }
    }
}