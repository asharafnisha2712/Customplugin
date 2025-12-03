package io.company.aiplugin;

import hudson.model.Item;
import hudson.model.Job;
import hudson.model.Run;
import jenkins.model.Jenkins;
import org.apache.commons.io.IOUtils;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Small helper to fetch console logs for a given job/build number.
 */
public final class LogExtractor {

    private LogExtractor() { /* utility */ }

    /**
     * Return up to maxChars characters of the build console log.
     *
     * @param jobFullName e.g. "folder/my-job" or "my-job"
     * @param buildNumber build number (1,2,3,...)
     * @param maxChars maximum number of characters to return (truncate if longer)
     * @return console text (possibly truncated)
     * @throws Exception on lookup errors
     */
    public static String getBuildLog(String jobFullName, int buildNumber, int maxChars) throws Exception {
        if (jobFullName == null || jobFullName.trim().isEmpty()) {
            throw new IllegalArgumentException("jobFullName must be provided");
        }

        Jenkins j = Jenkins.get();
        if (j == null) {
            throw new IllegalStateException("Jenkins instance not available");
        }

        Item item = j.getItemByFullName(jobFullName);
        if (!(item instanceof Job)) {
            throw new IllegalArgumentException("Job not found: " + jobFullName);
        }

        Job<?,?> job = (Job<?,?>) item;
        Run<?,?> run = job.getBuildByNumber(buildNumber);
        if (run == null) {
            throw new IllegalArgumentException("Build not found: " + jobFullName + " #" + buildNumber);
        }

        // Read the log stream (safe, limited)
        try (InputStream is = run.getLogInputStream()) {
            String full = IOUtils.toString(is, StandardCharsets.UTF_8);
            if (full.length() > maxChars) {
                // return the tail (more useful for debugging)
                return full.substring(full.length() - maxChars);
            }
            return full;
        }
    }
}
