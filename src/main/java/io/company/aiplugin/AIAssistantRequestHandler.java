package io.company.aiplugin;

import hudson.Extension;
import hudson.model.Job;
import hudson.model.Run;
import hudson.model.TopLevelItem;
import hudson.model.Jenkins;
import hudson.model.Item;
import hudson.model.AbstractProject;
import hudson.model.TaskListener;
import hudson.model.Result;

import hudson.model.UnprotectedRootAction;
import net.sf.json.JSONObject;
import org.apache.commons.io.IOUtils;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.StaplerResponse;

import javax.servlet.ServletException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * Provides an unsecured endpoint at /pipelineai/analyze
 * Query params:
 *   - job: full job name (required to fetch logs)
 *   - build: build number (optional)
 *   - prompt: user prompt (optional)
 *
 * This handler is intentionally simple and returns JSON.
 * In production you should secure the endpoint or require token-based auth,
 * and route requests to an internal AI backend.
 */
@Extension
public class AIAssistantRequestHandler implements UnprotectedRootAction {

    @Override
    public String getIconFileName() {
        return null; // hidden from classic UI navigation
    }

    @Override
    public String getDisplayName() {
        return null;
    }

    @Override
    public String getUrlName() {
        return "pipelineai";
    }

    /**
     * Example: GET /jenkins/pipelineai/analyze?job=my-folder/my-job&build=123&prompt=why+failed
     */
    public void doAnalyze(
            @QueryParameter("job") String jobFullName,
            @QueryParameter("build") String buildNumberStr,
            @QueryParameter("prompt") String prompt,
            StaplerResponse rsp
    ) throws IOException, ServletException {

        JSONObject out = new JSONObject();
        out.put("received_prompt", prompt == null ? "" : prompt);

        String logs = "";
        try {
            if (jobFullName != null && !jobFullName.trim().isEmpty() && buildNumberStr != null && !buildNumberStr.trim().isEmpty()) {
                int buildNumber = Integer.parseInt(buildNumberStr);
                logs = LogExtractor.getBuildLog(jobFullName, buildNumber, 20000); // limit chars
                out.put("found_build", true);
                out.put("job", jobFullName);
                out.put("build", buildNumber);
            } else {
                out.put("found_build", false);
            }
        } catch (Exception ex) {
            out.put("found_build", false);
            out.put("log_error", ex.getMessage());
        }

        // If an internal AI service URL is configured via env var, proxy the request
        String aiService = System.getenv("AI_SERVICE_URL"); // e.g. http://cb-ai-service.internal:9900/analyze
        if (aiService != null && !aiService.trim().isEmpty()) {
            try {
                // Build a simple JSON payload
                JSONObject payload = new JSONObject();
                payload.put("job", jobFullName == null ? "" : jobFullName);
                payload.put("build", buildNumberStr == null ? "" : buildNumberStr);
                payload.put("prompt", prompt == null ? "" : prompt);
                payload.put("log", logs == null ? "" : logs);

                // Perform HTTP POST to backend AI service
                // Use java.net for minimal dependency; optionally use Apache HttpClient.
                java.net.URL url = new java.net.URL(aiService);
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(body.length);
                conn.getOutputStream().write(body);
                conn.getOutputStream().flush();

                int code = conn.getResponseCode();
                String respBody = IOUtils.toString(conn.getInputStream(), StandardCharsets.UTF_8);
                out.put("ai_service_http_status", code);
                // Try to embed JSON response from AI service if valid
                try {
                    JSONObject aiResp = JSONObject.fromObject(respBody);
                    out.put("ai_response", aiResp);
                } catch (Exception e2) {
                    out.put("ai_response_text", respBody);
                }
                conn.disconnect();
            } catch (Exception e) {
                out.put("ai_proxy_error", e.getMessage());
            }
        } else {
            // No AI service configured — return safe mock analysis + simple rule hints
            JSONObject mock = new JSONObject();
            mock.put("summary", "No AI backend configured. Showing local hints and patterns.");
            String hint = generateSimpleHintFromLogs(logs, prompt);
            mock.put("hint", hint);
            out.put("ai_response", mock);
        }

        rsp.setContentType("application/json;charset=UTF-8");
        rsp.getWriter().println(out.toString(2));
    }

    /**
     * Extremely simple local hint generator: looks for common keywords and returns a short hint.
     * Replace with real analysis or call to hosted model in production.
     */
    private static String generateSimpleHintFromLogs(String logs, String prompt) {
        if (logs == null || logs.trim().isEmpty()) {
            return "No logs available to analyze. Provide job and build number.";
        }
        String l = logs.toLowerCase();
        if (l.contains("401") || l.contains("unauthorized") || l.contains("permission denied")) {
            return "It looks like a credentials/authorization issue (401/permission denied). Check repository or Nexus credentials configured in the job.";
        }
        if (l.contains("outofmemoryerror") || l.contains("java.lang.outofmemoryerror")) {
            return "Detected OutOfMemoryError. Increase JVM heap or agent memory.";
        }
        if (l.contains("could not find artifact") || l.contains("artifact not found") || l.contains("404")) {
            return "Artifact not found. Verify artifact coordinates and repository URL.";
        }
        if (l.contains("timeout") || l.contains("connection timed out")) {
            return "Network/timeout issue while contacting remote service. Retry or check network.";
        }
        if (prompt != null && !prompt.trim().isEmpty()) {
            return "Prompt received. No high-confidence pattern found; consider augmenting with your runbook text or checking earlier stages.";
        }
        return "No obvious pattern found in logs. Inspect the error lines and stacktrace for 'Exception' or 'Caused by' hints.";
    }
}
