package ch.ksfx.model;

import java.util.Arrays;
import java.util.List;

/**
 * Which agent CLI an access (account) runs its agents on (concept "Codex and Gemini as additional
 * CLI providers", KSFX wiki). The implementation behind each is an AgentCliProvider; a provider is
 * {@link #isAvailable() available} once that implementation exists - until then it can be seen in
 * the access form but not chosen.
 */
public enum AgenticProvider
{
    CLAUDE("Claude Code", true,
            Arrays.asList(AgenticAuthMode.API_KEY, AgenticAuthMode.SETUP_TOKEN, AgenticAuthMode.OAUTH),
            "sonnet / opus / fable / claude-sonnet-5-5 - empty = provider's own default",
            "default / acceptEdits / bypassPermissions / plan"),
    CODEX("OpenAI Codex", true,
            Arrays.asList(AgenticAuthMode.API_KEY, AgenticAuthMode.OAUTH), // OAUTH = ChatGPT login, done in KSFX
            "an OpenAI model id - empty = Codex's own default",
            "default / acceptEdits / bypassPermissions / plan (mapped to Codex sandbox modes)"),
    GEMINI("Google Gemini", true,
            Arrays.asList(AgenticAuthMode.API_KEY, AgenticAuthMode.SETUP_TOKEN), // SETUP_TOKEN = pasted Google login (oauth_creds.json)
            "a Gemini model id - empty = Gemini CLI's own default",
            "default / acceptEdits / bypassPermissions / plan (Gemini approval modes) - only bypassPermissions has a shell, so curl/KSFX API and builds need it");

    private final String label;
    private final boolean available;
    private final List<AgenticAuthMode> authModes;
    private final String modelHint;
    private final String permissionModeHint;

    AgenticProvider(String label, boolean available, List<AgenticAuthMode> authModes, String modelHint, String permissionModeHint)
    {
        this.label = label;
        this.available = available;
        this.authModes = authModes;
        this.modelHint = modelHint;
        this.permissionModeHint = permissionModeHint;
    }

    public String getLabel() { return label; }

    /** Whether agents can run on it yet - false until its AgentCliProvider is built. */
    public boolean isAvailable() { return available; }

    /** How an access of this provider can authenticate. */
    public List<AgenticAuthMode> getAuthModes() { return authModes; }

    public boolean supports(AgenticAuthMode authMode) { return authModes.contains(authMode); }

    public String getModelHint() { return modelHint; }

    public String getPermissionModeHint() { return permissionModeHint; }
}
