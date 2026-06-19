import java.io.*;
import java.util.*;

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
            if (input.trim().isEmpty()) continue;

            if (hasPipeOutsideQuotes(input)) {
                runPipeline(input);
                continue;
            }

            List<String> tokens = parseInput(input);
            if (tokens.isEmpty()) continue;

            boolean background = false;
            if (tokens.get(tokens.size() - 1).equals("&")) {
                background = true;
                tokens = tokens.subList(0, tokens.size() - 1);
            }
            if (tokens.isEmpty()) continue;

            String stdoutFile = null, stderrFile = null;
            boolean appendOut = false, appendErr = false;
            List<String> cleanTokens = new ArrayList<>();
            for (int i = 0; i < tokens.size(); i++) {
                String t = tokens.get(i);
                if ((t.equals(">") || t.equals("1>")) && i + 1 < tokens.size()) { stdoutFile = tokens.get(++i); appendOut = false; }
                else if ((t.equals(">>") || t.equals("1>>")) && i + 1 < tokens.size()) { stdoutFile = tokens.get(++i); appendOut = true; }
                else if (t.equals("2>") && i + 1 < tokens.size()) { stderrFile = tokens.get(++i); appendErr = false; }
                else if (t.equals("2>>") && i + 1 < tokens.size()) { stderrFile = tokens.get(++i); appendErr = true; }
                else cleanTokens.add(t);
            }
            tokens = cleanTokens;
            if (tokens.isEmpty()) continue;

            String command = tokens.get(0);
            List<String> cmdArgs = tokens.subList(1, tokens.size());
            File outFile = stdoutFile != null ? resolvePath(stdoutFile) : null;
            File errFile = stderrFile != null ? resolvePath(stderrFile) : null;
            ensureParentDir(outFile);
            ensureParentDir(errFile);

            if (command.equals("exit")) System.exit(0);

            if (BUILTINS.contains(command)) {
                runBuiltin(command, cmdArgs, outFile, appendOut, errFile, appendErr);
                continue;
            }

            String path = findExecutable(command);
            if (path != null) {
                runProgram(command, tokens, outFile, appendOut, errFile, appendErr, background, String.join(" ", tokens));
            } else {
                System.out.println(command + ": command not found");
            }
        }
    }

    private static void runPipeline(String input) throws Exception {
        List<String> parts = splitOnPipe(input);
        int n = parts.size();
        if (n < 2) return;

        List<List<String>> segments = new ArrayList<>();
        for (String part : parts) segments.add(parseInput(part.trim()));

        // Check if any segment is a builtin
        boolean hasBuiltin = false;
        for (List<String> seg : segments) {
            if (!seg.isEmpty() && (BUILTINS.contains(seg.get(0)) || seg.get(0).equals("exit"))) {
                hasBuiltin = true;
                break;
            }
        }

        if (!hasBuiltin) {
            // All external: use startPipeline for reliable streaming
            runExternalPipeline(segments);
        } else {
            // Mixed: manual piping with threads
            runMixedPipeline(segments);
        }
    }

    private static void runExternalPipeline(List<List<String>> segments) throws Exception {
        List<ProcessBuilder> builders = new ArrayList<>();
        for (List<String> tokens : segments) {
            if (tokens.isEmpty()) continue;
            ProcessBuilder pb = new ProcessBuilder(tokens);
            pb.directory(new File(currentDir));
            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
            builders.add(pb);
        }
        builders.get(0).redirectInput(ProcessBuilder.Redirect.INHERIT);
        builders.get(builders.size() - 1).redirectOutput(ProcessBuilder.Redirect.INHERIT);

        List<Process> pipeline = ProcessBuilder.startPipeline(builders);
        for (Process p : pipeline) p.waitFor();
    }

    private static void runMixedPipeline(List<List<String>> segments) throws Exception {
        int n = segments.size();

        PipedOutputStream[] pipeOuts = new PipedOutputStream[n - 1];
        PipedInputStream[]  pipeIns  = new PipedInputStream[n - 1];
        for (int i = 0; i < n - 1; i++) {
            pipeOuts[i] = new PipedOutputStream();
            pipeIns[i]  = new PipedInputStream(pipeOuts[i], 65536);
        }

        List<Thread>  builtinThreads = new ArrayList<>();
        List<Process> processes      = new ArrayList<>();

        for (int i = 0; i < n; i++) {
            List<String> tokens = segments.get(i);
            if (tokens.isEmpty()) continue;

            String cmd = tokens.get(0);
            boolean isBuiltin = BUILTINS.contains(cmd) || cmd.equals("exit");

            final InputStream  segIn  = (i == 0)     ? null : pipeIns[i - 1];
            final OutputStream segOut = (i == n - 1) ? null : pipeOuts[i];

            if (isBuiltin) {
                final List<String> args = tokens.subList(1, tokens.size());
                final String command = cmd;

                Thread t = new Thread(() -> {
                    PrintStream oldOut = System.out;
                    InputStream oldSysIn = System.in;
                    try {
                        PrintStream newOut = (segOut != null)
                            ? new PrintStream(segOut, true)
                            : new PrintStream(new FileOutputStream(FileDescriptor.out), true);
                        System.setOut(newOut);
                        if (segIn != null) System.setIn(segIn);

                        runBuiltinIO(command, args);

                        newOut.flush();
                        if (segOut != null) segOut.close();
                    } catch (Exception e) {
                        // ignore
                    } finally {
                        System.setOut(oldOut);
                        System.setIn(oldSysIn);
                    }
                });
                builtinThreads.add(t);
                t.start();

            } else {
                ProcessBuilder pb = new ProcessBuilder(tokens);
                pb.directory(new File(currentDir));
                pb.redirectError(ProcessBuilder.Redirect.INHERIT);

                if (i == 0)     pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
                if (i == n - 1) pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);

                Process proc = pb.start();
                processes.add(proc);

                if (segIn != null) {
                    final InputStream src = segIn;
                    final OutputStream dst = proc.getOutputStream();
                    Thread feeder = new Thread(() -> {
                        try { src.transferTo(dst); dst.close(); } catch (Exception e) {}
                    });
                    feeder.setDaemon(true);
                    feeder.start();
                }

                if (segOut != null) {
                    final InputStream src = proc.getInputStream();
                    final OutputStream dst = segOut;
                    Thread forwarder = new Thread(() -> {
                        try { src.transferTo(dst); dst.close(); } catch (Exception e) {}
                    });
                    forwarder.setDaemon(true);
                    forwarder.start();
                }
            }
        }

        for (Thread t : builtinThreads) t.join();
        for (Process p : processes) p.waitFor();
    }

    private static void runBuiltinIO(String command, List<String> args) {
        switch (command) {
            case "echo":
                System.out.println(String.join(" ", args));
                break;
            case "pwd":
                System.out.println(currentDir);
                break;
            case "cd":
                handleCd(args.isEmpty() ? "" : args.get(0));
                break;
            case "jobs":
                printJobs();
                break;
            case "type":
                String arg = args.isEmpty() ? "" : args.get(0);
                if (BUILTINS.contains(arg) || arg.equals("exit")) {
                    System.out.println(arg + " is a shell builtin");
                } else {
                    String execPath = findExecutable(arg);
                    if (execPath != null) System.out.println(arg + " is " + execPath);
                    else System.out.println(arg + ": not found");
                }
                break;
            case "exit":
                System.exit(0);
                break;
        }
    }

    private static boolean hasPipeOutsideQuotes(String input) {
        boolean inSingle = false, inDouble = false;
        for (char c : input.toCharArray()) {
            if (c == '\'' && !inDouble) inSingle = !inSingle;
            else if (c == '"' && !inSingle) inDouble = !inDouble;
            else if (c == '|' && !inSingle && !inDouble) return true;
        }
        return false;
    }

    private static List<String> splitOnPipe(String input) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingle = false, inDouble = false;
        for (char c : input.toCharArray()) {
            if (c == '\'' && !inDouble) { inSingle = !inSingle; current.append(c); }
            else if (c == '"' && !inSingle) { inDouble = !inDouble; current.append(c); }
            else if (c == '|' && !inSingle && !inDouble) { parts.add(current.toString().trim()); current.setLength(0); }
            else current.append(c);
        }
        parts.add(current.toString().trim());
        return parts;
    }

    private static void reapCompletedJobs() {
        List<Integer> jobNumbers = new ArrayList<>(jobs.keySet());
        List<Integer> toRemove = new ArrayList<>();
        for (int jn : jobNumbers) if (!jobs.get(jn).process.isAlive()) toRemove.add(jn);

        int last = jobNumbers.isEmpty() ? -1 : jobNumbers.get(jobNumbers.size() - 1);
        int prev = jobNumbers.size() >= 2 ? jobNumbers.get(jobNumbers.size() - 2) : -1;

        for (int jn : toRemove) {
            Job job = jobs.get(jn);
            String m = jn == last ? "+" : jn == prev ? "-" : " ";
            System.out.println("[" + jn + "]" + m + "  " + String.format("%-24s", "Done") + job.commandLine);
            jobs.remove(jn);
        }
        System.out.flush();
    }

    private static void printJobs() {
        List<Integer> jobNumbers = new ArrayList<>(jobs.keySet());
        int last = jobNumbers.isEmpty() ? -1 : jobNumbers.get(jobNumbers.size() - 1);
        int prev = jobNumbers.size() >= 2 ? jobNumbers.get(jobNumbers.size() - 2) : -1;
        List<Integer> toRemove = new ArrayList<>();

        for (int jn : jobNumbers) {
            Job job = jobs.get(jn);
            String m = jn == last ? "+" : jn == prev ? "-" : " ";
            boolean done = !job.process.isAlive();
            System.out.println("[" + jn + "]" + m + "  " + String.format("%-24s", done ? "Done" : "Running") + job.commandLine + (done ? "" : " &"));
            if (done) toRemove.add(jn);
        }
        for (int jn : toRemove) jobs.remove(jn);
        System.out.flush();
    }

    private static void ensureParentDir(File file) {
        if (file == null) return;
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
    }

    private static void runBuiltin(String command, List<String> cmdArgs, File outFile, boolean appendOut, File errFile, boolean appendErr) {
        PrintStream origOut = System.out, origErr = System.err;
        PrintStream redirOut = null, redirErr = null;
        try {
            if (outFile != null) { redirOut = new PrintStream(new FileOutputStream(outFile, appendOut)); System.setOut(redirOut); }
            if (errFile != null) { redirErr = new PrintStream(new FileOutputStream(errFile, appendErr)); System.setErr(redirErr); }
            runBuiltinIO(command, cmdArgs);
        } catch (Exception e) {
            System.err.println("Error: " + e.getMessage());
        } finally {
            if (redirOut != null) { System.setOut(origOut); redirOut.close(); }
            if (redirErr != null) { System.setErr(origErr); redirErr.close(); }
        }
    }

    private static File resolvePath(String path) {
        return path.startsWith("/") ? new File(path) : new File(currentDir, path);
    }

    private static List<String> parseInput(String input) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingle = false, inDouble = false, started = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (inSingle) {
                if (c == '\'') inSingle = false; else current.append(c);
            } else if (inDouble) {
                if (c == '"') { inDouble = false; }
                else if (c == '\\' && i + 1 < input.length() && "\"\\$`".indexOf(input.charAt(i+1)) >= 0) { current.append(input.charAt(++i)); }
                else current.append(c);
            } else {
                if (c == '\\') { if (i + 1 < input.length()) current.append(input.charAt(++i)); started = true; }
                else if (c == '\'') { inSingle = true; started = true; }
                else if (c == '"') { inDouble = true; started = true; }
                else if (c == '>') {
                    if (started) { tokens.add(current.toString()); current.setLength(0); started = false; }
                    if (i + 1 < input.length() && input.charAt(i+1) == '>') { tokens.add(">>"); i++; } else tokens.add(">");
                } else if (c == '&') {
                    if (started) { tokens.add(current.toString()); current.setLength(0); started = false; }
                    tokens.add("&");
                } else if (c == ' ' || c == '\t') {
                    if (started) { tokens.add(current.toString()); current.setLength(0); started = false; }
                } else { current.append(c); started = true; }
            }
        }
        if (started) tokens.add(current.toString());

        List<String> merged = new ArrayList<>();
        for (String t : tokens) {
            if ((t.equals(">") || t.equals(">>")) && !merged.isEmpty() &&
                (merged.get(merged.size()-1).equals("1") || merged.get(merged.size()-1).equals("2"))) {
                merged.set(merged.size()-1, merged.get(merged.size()-1) + t);
            } else merged.add(t);
        }
        return merged;
    }

    private static void handleCd(String targetPath) {
        if (targetPath.isEmpty()) return;
        if (targetPath.equals("~")) { String h = System.getenv("HOME"); if (h != null) targetPath = h; }
        else if (targetPath.startsWith("~/")) { String h = System.getenv("HOME"); if (h != null) targetPath = h + targetPath.substring(1); }
        File target = targetPath.startsWith("/") ? new File(targetPath) : new File(currentDir, targetPath);
        if (target.isDirectory()) {
            try { currentDir = target.getCanonicalPath(); } catch (Exception e) { currentDir = target.getAbsolutePath(); }
        } else System.out.println("cd: " + targetPath + ": No such file or directory");
    }

    private static String findExecutable(String command) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null) return null;
        for (String dir : pathEnv.split(File.pathSeparator)) {
            File f = new File(dir, command);
            if (f.isFile() && f.canExecute()) return f.getPath();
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
            } else process.waitFor();
        } catch (Exception e) {
            System.out.println(command + ": command not found");
        }
    }
}