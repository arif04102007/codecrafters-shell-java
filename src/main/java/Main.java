// Replace reapCompletedJobs() with this:
private static void reapCompletedJobs() {
    List<Integer> jobNumbers = new ArrayList<>(jobs.keySet());
    List<Integer> toRemove = new ArrayList<>();

    for (int jobNumber : jobNumbers) {
        Job job = jobs.get(jobNumber);
        if (!job.process.isAlive()) {
            toRemove.add(jobNumber);
        }
    }

    // Calculate markers BEFORE removal
    int lastJob = jobNumbers.isEmpty() ? -1 : jobNumbers.get(jobNumbers.size() - 1);
    int secondLast = jobNumbers.size() >= 2 ? jobNumbers.get(jobNumbers.size() - 2) : -1;

    for (int jobNumber : toRemove) {
        Job job = jobs.get(jobNumber);
        String marker;
        if (jobNumber == lastJob) marker = "+";
        else if (jobNumber == secondLast) marker = "-";
        else marker = " ";

        String statusPadded = String.format("%-24s", "Done");
        System.out.println("[" + jobNumber + "]" + marker + "  " + statusPadded + job.commandLine);
        jobs.remove(jobNumber);
    }
}

// Replace printJobs() with this — no reaping inside, just print in order:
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
        String status = done ? "Done" : "Running";
        String statusPadded = String.format("%-24s", status);
        String suffix = done ? "" : " &";
        System.out.println("[" + jobNumber + "]" + marker + "  " + statusPadded + job.commandLine + suffix);

        if (done) toRemove.add(jobNumber);
    }

    for (int jobNumber : toRemove) {
        jobs.remove(jobNumber);
    }
}