private static void printJobs() {
    List<Integer> jobNumbers = new ArrayList<>(jobs.keySet());
    
    int currentJobNumber = jobNumbers.isEmpty() ? -1 : jobNumbers.get(jobNumbers.size() - 1);
    int previousJobNumber = jobNumbers.size() >= 2 ? jobNumbers.get(jobNumbers.size() - 2) : -1;
    
    for (Map.Entry<Integer, Job> entry : jobs.entrySet()) {
        int jobNumber = entry.getKey();
        Job job = entry.getValue();
        
        String marker;
        if (jobNumber == currentJobNumber) {
            marker = "+";
        } else if (jobNumber == previousJobNumber) {
            marker = "-";
        } else {
            marker = " ";
        }
        
        String statusPadded = String.format("%-24s", "Running");
        
        System.out.println("[" + jobNumber + "]" + marker + "  " + statusPadded + job.commandLine);
    }
}