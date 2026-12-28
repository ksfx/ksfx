package ch.ksfx.services.program;

import ch.ksfx.dao.AgenticConfigDAO;
import ch.ksfx.dao.ProjectSecretDAO;
import ch.ksfx.model.Agent;
import ch.ksfx.model.AgenticConfig;
import ch.ksfx.model.Project;
import ch.ksfx.model.ProjectSecret;
import ch.ksfx.services.agentic.AgentWorkspaceService;
import ch.ksfx.services.agentic.AgenticDockerService;
import ch.ksfx.services.git.ActivityGitRepositoryService;
import ch.ksfx.services.systemlogger.SystemLogger;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Activities and reports of an isolated workspace are ordinary programs in its container, in any
 * language, instead of Groovy inside KSFX. This service is everything KSFX does with them:
 * <ul>
 *     <li><b>publish</b> - an agent built a program in its working folder; KSFX checks its
 *     {@code ksfx.json}, takes a copy (into Git first when Git sync is on - Git is the master, as
 *     for Groovy) and puts the published state under {@code shared/ksfx/activities|reports/&lt;slug&gt;};</li>
 *     <li><b>run</b> - KSFX calls the program's command inside the container as the agent user,
 *     hands over inputs and the workspace's shared credentials as environment variables, streams
 *     the output and reads the result folder afterwards.</li>
 * </ul>
 * Nothing of the program ever runs in the KSFX process; KSFX only reads plain files it has checked
 * not to be links leading out of the workspace. What a program writes is untrusted content.
 */
@Service
public class ContainerProgramService
{
    public enum Type
    {
        ACTIVITY("activities"), REPORT("reports");

        public final String directory;

        Type(String directory)
        {
            this.directory = directory;
        }

        public static Type of(String value)
        {
            if (value != null) {
                String v = value.trim().toLowerCase();

                if (v.equals("activity") || v.equals("activities") || v.equals("service")) {
                    return ACTIVITY;
                }

                if (v.equals("report") || v.equals("reports")) {
                    return REPORT;
                }
            }

            throw new IllegalArgumentException("\"type\" must be \"activity\" or \"report\"");
        }
    }

    /** Where the published programs live inside the workspace's shared folder, and inside the Git repository. */
    public static final String PUBLISHED_DIRECTORY = "ksfx";
    public static final String GIT_DIRECTORY = "programs";

    private static final String CONTAINER_WORKSPACE = "/workspace";
    private static final String STATE_DIRECTORY = ".ksfx";
    private static final Pattern SLUG = Pattern.compile("[a-z0-9][a-z0-9-]{0,59}");
    private static final Pattern ENV_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern RUN_KEY = Pattern.compile("[a-z0-9-]{1,80}");

    private static final int MAX_FILES = 500;
    private static final long MAX_BYTES = 20L * 1024 * 1024;
    private static final long MAX_SPEC_BYTES = 64 * 1024;
    private static final long MAX_OUTPUT_BYTES = 25L * 1024 * 1024;
    private static final int MAX_CONSOLE_CHARS = 2 * 1024 * 1024;
    private static final int SETUP_TIMEOUT_SECONDS = 15 * 60;

    /** Regenerable folders: never part of a published program (and never in the workspace backup). */
    private static final Set<String> SKIPPED_DIRECTORIES = new HashSet<>(Arrays.asList(
            "node_modules", ".venv", "venv", "__pycache__", ".cache", ".pytest_cache", ".git", ".gradle", ".m2", ".npm"));
    /**
     * Folder names the workspace backup leaves out as "build output". A program whose own code sat
     * in one of them would silently be missing from the backup, so publishing refuses them.
     */
    private static final Set<String> REFUSED_DIRECTORIES = new HashSet<>(Arrays.asList("target", "build", "dist", "out", "vendor"));
    private static final Set<String> RESERVED_ENV = new HashSet<>(Arrays.asList(
            "PATH", "HOME", "USER", "SHELL", "PWD", "IFS", "LD_PRELOAD", "LD_LIBRARY_PATH", "BASH_ENV", "ENV"));

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final AgenticConfigDAO agenticConfigDAO;
    private final AgentWorkspaceService agentWorkspaceService;
    private final AgenticDockerService agenticDockerService;
    private final ActivityGitRepositoryService activityGitRepositoryService;
    private final ProjectSecretDAO projectSecretDAO;
    private final SystemLogger systemLogger;

    @org.springframework.beans.factory.annotation.Autowired
    private ch.ksfx.services.mail.MailService mailService;

    @org.springframework.beans.factory.annotation.Autowired
    private ch.ksfx.dao.ProjectMembershipDAO projectMembershipDAO;

    private final Map<String, Object> programLocks = new ConcurrentHashMap<>();

    public ContainerProgramService(AgenticConfigDAO agenticConfigDAO, AgentWorkspaceService agentWorkspaceService,
                                   AgenticDockerService agenticDockerService, ActivityGitRepositoryService activityGitRepositoryService,
                                   ProjectSecretDAO projectSecretDAO, SystemLogger systemLogger)
    {
        this.agenticConfigDAO = agenticConfigDAO;
        this.agentWorkspaceService = agentWorkspaceService;
        this.agenticDockerService = agenticDockerService;
        this.activityGitRepositoryService = activityGitRepositoryService;
        this.projectSecretDAO = projectSecretDAO;
        this.systemLogger = systemLogger;
    }

    /** Programs exist only where there is a container to run them in. */
    public boolean available(Project project)
    {
        return project != null && project.getDockerIsolationEnabled();
    }

    public Object lockFor(Project project, Type type, String slug)
    {
        return programLocks.computeIfAbsent(project.getId() + "/" + type + "/" + slug, key -> new Object());
    }

    public static String gitPath(Type type, String slug)
    {
        return GIT_DIRECTORY + "/" + type.directory + "/" + slug;
    }

    /** The published folder as the container sees it. */
    public static String containerDirectory(Type type, String slug)
    {
        return CONTAINER_WORKSPACE + "/shared/" + PUBLISHED_DIRECTORY + "/" + type.directory + "/" + slug;
    }

    // ------------------------------------------------------------------ publish

    public static class Published
    {
        public final Type type;
        public final String slug;
        public final ProgramSpec spec;
        public final String gitPath;
        public final int files;
        /** What publishing replaced although somebody had changed it by hand since the last publish - told to whoever published. */
        public final List<String> warnings = new ArrayList<>();
        /** The description as it was published the last time (null: never, or before KSFX kept track). */
        public final String previousSpecJson;

        Published(Type type, String slug, ProgramSpec spec, String gitPath, int files, String previousSpecJson)
        {
            this.type = type;
            this.slug = slug;
            this.spec = spec;
            this.gitPath = gitPath;
            this.files = files;
            this.previousSpecJson = previousSpecJson;
        }
    }

    /** A folder in the workspace that could be published: it has a ksfx.json. */
    public static class Candidate
    {
        public final String path;
        public final String name;
        public final String slug;

        Candidate(String path, String name, String slug)
        {
            this.path = path;
            this.name = name;
            this.slug = slug;
        }

        public String getPath() { return path; }
        public String getName() { return name; }
        public String getSlug() { return slug; }
    }

    /**
     * The folders of the workspace a person could publish from: every folder with a ksfx.json, a few
     * levels deep, without the published area and without installed packages. Never throws.
     */
    public List<Candidate> candidates(Project project)
    {
        List<Candidate> found = new ArrayList<>();

        if (!available(project)) {
            return found;
        }

        try {
            Path projectRoot = agentWorkspaceService.resolveProjectWorkspace(project, agenticConfigDAO.getAgenticConfig()).toAbsolutePath().normalize();
            Path publishedArea = projectRoot.resolve("shared").resolve(PUBLISHED_DIRECTORY);
            int[] visited = {0};

            Files.walkFileTree(projectRoot, java.util.EnumSet.noneOf(java.nio.file.FileVisitOption.class), 7, new SimpleFileVisitor<Path>()
            {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs)
                {
                    String name = dir.equals(projectRoot) ? "" : dir.getFileName().toString();

                    if (dir.equals(publishedArea) || name.startsWith(".") || SKIPPED_DIRECTORIES.contains(name) || REFUSED_DIRECTORIES.contains(name)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }

                    if (++visited[0] > 20000 || found.size() >= 100) {
                        return FileVisitResult.TERMINATE;
                    }

                    Path specFile = dir.resolve(ProgramSpec.FILE_NAME);

                    if (!dir.equals(projectRoot) && Files.isRegularFile(specFile, LinkOption.NOFOLLOW_LINKS)) {
                        String programName = null;

                        try {
                            if (Files.size(specFile) <= MAX_SPEC_BYTES) {
                                programName = ProgramSpec.stored(new String(Files.readAllBytes(specFile), StandardCharsets.UTF_8)).name;
                            }
                        } catch (Exception e) {
                            // unreadable: listed by its folder, publishing says what is wrong
                        }

                        String relative = projectRoot.relativize(dir).toString().replace('\\', '/');
                        found.add(new Candidate(relative, programName == null || programName.trim().isEmpty() ? dir.getFileName().toString() : programName.trim(), slugify(dir.getFileName().toString())));

                        return FileVisitResult.SKIP_SUBTREE; // a program's own subfolders are part of it
                    }

                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc)
                {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (Exception e) {
            systemLogger.logMessage("PROGRAM", "Could not list the folders with a " + ProgramSpec.FILE_NAME + " (workspace " + project.getId() + ")", e);
        }

        found.sort(Comparator.comparing(candidate -> candidate.path));

        return found;
    }

    /**
     * Takes the program an agent built at {@code path} and makes it the published state. Throws
     * IllegalArgumentException with a message for the agent when the folder or its ksfx.json is not
     * acceptable; IOException when copying or Git failed (nothing is published then).
     */
    public Published publish(Agent agent, Type type, String path, String requestedSlug) throws IOException
    {
        return publish(agent.getProject(), agent, agent.getName(), type, path, requestedSlug);
    }

    /**
     * The same for a person (no agent): {@code path} is then relative to the workspace, e.g.
     * "shared/monthly-sales" or "agent-12/code/monthly-sales". Same checks, same result.
     */
    public Published publish(Project project, Agent agent, String who, Type type, String path, String requestedSlug) throws IOException
    {
        if (!available(project)) {
            throw new IllegalArgumentException("Programs can only be published in a workspace with container isolation.");
        }

        AgenticConfig config = agenticConfigDAO.getAgenticConfig();
        Path projectRoot = agentWorkspaceService.resolveProjectWorkspace(project, config).toAbsolutePath().normalize();
        Path source = resolveSource(agent, config, projectRoot, path);

        ProgramSpec spec = ProgramSpec.parse(readSpec(source), type == Type.REPORT);
        List<Path> files = collectFiles(source);

        String slug = requestedSlug != null && !requestedSlug.trim().isEmpty() ? requestedSlug.trim().toLowerCase() : slugify(source.getFileName().toString());

        if (!SLUG.matcher(slug).matches()) {
            throw new IllegalArgumentException("\"slug\" must be lower-case letters, digits and hyphens (at most 60), e.g. \"monthly-sales\" - got \"" + slug + "\"");
        }

        String gitPath = null;
        Published published;

        synchronized (lockFor(project, type, slug)) {
            Map<String, String> last = readPublishRecord(projectRoot, type, slug);
            boolean changedInGit = false;

            if (activityGitRepositoryService.isActive(project)) {
                gitPath = gitPath(type, slug);

                try {
                    activityGitRepositoryService.sync(project);
                    Path gitDirectory = activityGitRepositoryService.resolveProgramDirectory(project, gitPath);

                    // Git holds something else than what was published the last time: somebody changed
                    // the program there by hand. Publishing replaces it all the same (Git keeps the
                    // history) - but whoever publishes is told.
                    changedInGit = last.get("tree") != null && Files.isDirectory(gitDirectory, LinkOption.NOFOLLOW_LINKS)
                            && !last.get("tree").equals(fingerprint(gitDirectory));

                    replaceTree(source, files, gitDirectory, false);
                    activityGitRepositoryService.commitAndPush(project, "Publish " + (type == Type.REPORT ? "report" : "activity") + " program: " + slug + " (" + who + ")");
                } catch (IOException e) {
                    throw e;
                } catch (Exception e) {
                    throw new IOException("Could not write the program to the Git repository: " + e.getMessage(), e);
                }
            }

            Path publishedDirectory = publishedDirectory(projectRoot, type, slug);
            replaceTree(source, files, publishedDirectory, true);

            published = new Published(type, slug, spec, gitPath, files.size(), last.get("spec"));

            if (changedInGit) {
                published.warnings.add("The program had been changed in Git since it was last published. This publish replaced that state - it is still in the Git history of " + gitPath + ". To keep such changes, take the Git state into your folder before publishing.");
            }

            writePublishRecord(projectRoot, type, slug, fingerprint(publishedDirectory), spec.toJson());
        }

        return published;
    }

    // What was published the last time (fingerprint of the files, the description): lets the next
    // publish notice what people changed by hand in between. Kept beside runs and caches; losing it
    // only loses the notice.
    private Path publishRecord(Path projectRoot, Type type, String slug)
    {
        return projectRoot.resolve(STATE_DIRECTORY).resolve("published").resolve(type.directory + "-" + slug + ".json");
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> readPublishRecord(Path projectRoot, Type type, String slug)
    {
        Map<String, String> record = new LinkedHashMap<>();

        try {
            Path file = publishRecord(projectRoot, type, slug);

            if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.size(file) <= 4 * MAX_SPEC_BYTES) {
                Map<String, Object> read = MAPPER.readValue(Files.readAllBytes(file), Map.class);

                for (String key : Arrays.asList("tree", "spec")) {
                    if (read.get(key) instanceof String) {
                        record.put(key, (String) read.get(key));
                    }
                }
            }
        } catch (Exception e) {
            // unreadable: as if never published
        }

        return record;
    }

    private void writePublishRecord(Path projectRoot, Type type, String slug, String tree, String specJson)
    {
        try {
            Path file = publishRecord(projectRoot, type, slug);
            Files.createDirectories(file.getParent());

            if (Files.isSymbolicLink(file)) {
                Files.delete(file);
            }

            Map<String, String> record = new LinkedHashMap<>();
            record.put("tree", tree);
            record.put("spec", specJson);
            Files.write(file, MAPPER.writeValueAsBytes(record));
        } catch (Exception e) {
            systemLogger.logMessage("PROGRAM", "Could not note what was published for " + type + "/" + slug, e);
        }
    }

    /** Names and contents of every plain file below {@code directory}, as one value to compare. */
    private String fingerprint(Path directory) throws IOException
    {
        List<Path> files;

        try (Stream<Path> walk = Files.walk(directory)) {
            files = walk.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)).sorted(Comparator.comparing(Path::toString)).collect(Collectors.toList());
        }

        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");

            for (Path file : files) {
                digest.update(directory.relativize(file).toString().replace('\\', '/').getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
                digest.update(Files.readAllBytes(file));
                digest.update((byte) 0);
            }

            StringBuilder hex = new StringBuilder();

            for (byte b : digest.digest()) {
                hex.append(String.format("%02x", b));
            }

            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    private Path resolveSource(Agent agent, AgenticConfig config, Path projectRoot, String path) throws IOException
    {
        if (path == null || path.trim().isEmpty()) {
            throw new IllegalArgumentException("\"path\" is required - the folder of the program, relative to your working folder (e.g. \"code/monthly-sales\") or starting with \"shared/\"");
        }

        String cleaned = path.trim().replace('\\', '/');
        Path source;

        if (cleaned.startsWith(CONTAINER_WORKSPACE + "/")) {
            source = projectRoot.resolve(cleaned.substring(CONTAINER_WORKSPACE.length() + 1));
        } else if (cleaned.startsWith("/")) {
            throw new IllegalArgumentException("\"path\" must be inside the workspace: relative to your working folder, or starting with \"shared/\" or \"" + CONTAINER_WORKSPACE + "/\"");
        } else if (cleaned.startsWith("shared/") || agent == null) {
            source = projectRoot.resolve(cleaned);
        } else {
            source = agentWorkspaceService.resolveWorkspace(agent, config).toAbsolutePath().resolve(cleaned);
        }

        source = source.normalize();

        if (!source.startsWith(projectRoot) || source.equals(projectRoot)) {
            throw new IllegalArgumentException("\"path\" must point to a folder inside the workspace");
        }

        if (source.startsWith(projectRoot.resolve("shared").resolve(PUBLISHED_DIRECTORY))) {
            throw new IllegalArgumentException("shared/" + PUBLISHED_DIRECTORY + " holds the published programs. Build the program in your working folder and publish it from there.");
        }

        if (!Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("No folder at \"" + path + "\"");
        }

        // A link anywhere above the folder could lead out of the workspace - KSFX reads these
        // files with its own rights on the server, so the real location has to be inside.
        if (!source.toRealPath().startsWith(projectRoot.toRealPath())) {
            throw new IllegalArgumentException("\"path\" must point to a real folder inside the workspace, not through a link");
        }

        return source;
    }

    private String readSpec(Path source) throws IOException
    {
        Path specFile = source.resolve(ProgramSpec.FILE_NAME);

        if (!Files.isRegularFile(specFile, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("The folder needs a " + ProgramSpec.FILE_NAME + " that describes the program (name, command, inputs).");
        }

        if (Files.size(specFile) > MAX_SPEC_BYTES) {
            throw new IllegalArgumentException(ProgramSpec.FILE_NAME + " is too large");
        }

        try {
            return new String(Files.readAllBytes(specFile), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalArgumentException(ProgramSpec.FILE_NAME + " cannot be read by KSFX - make the program folder readable (chmod -R a+rX)");
        }
    }

    /** Every regular file of the program, relative order stable; refuses links and oversized folders. */
    private List<Path> collectFiles(Path source) throws IOException
    {
        List<Path> files = new ArrayList<>();
        long[] bytes = {0};

        try {
            Files.walkFileTree(source, new SimpleFileVisitor<Path>()
            {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs)
                {
                    if (dir.equals(source)) {
                        return FileVisitResult.CONTINUE;
                    }

                    String name = dir.getFileName().toString();

                    if (SKIPPED_DIRECTORIES.contains(name)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }

                    if (REFUSED_DIRECTORIES.contains(name)) {
                        throw new IllegalArgumentException("Folder \"" + source.relativize(dir) + "\": the names target, build, dist, out and vendor are left out of the workspace backup. Rename the folder, or keep generated files outside the program folder.");
                    }

                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs)
                {
                    if (attrs.isSymbolicLink() || !attrs.isRegularFile()) {
                        throw new IllegalArgumentException("\"" + source.relativize(file) + "\" is a link or special file - a program may only contain plain files and folders.");
                    }

                    bytes[0] += attrs.size();
                    files.add(file);

                    if (files.size() > MAX_FILES) {
                        throw new IllegalArgumentException("A program may have at most " + MAX_FILES + " files. Keep installed packages out of the folder (use \"setup\" and $KSFX_CACHE_DIR).");
                    }

                    if (bytes[0] > MAX_BYTES) {
                        throw new IllegalArgumentException("A program may be at most " + (MAX_BYTES / 1024 / 1024) + " MB. Keep data and installed packages out of the folder.");
                    }

                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc)
                {
                    throw new IllegalArgumentException("\"" + source.relativize(file) + "\" cannot be read by KSFX - make the program folder readable (chmod -R a+rX)");
                }
            });
        } catch (java.nio.file.AccessDeniedException e) {
            throw new IllegalArgumentException("The program folder cannot be read by KSFX - make it readable (chmod -R a+rX)");
        }

        files.sort(Comparator.comparing(Path::toString));

        return files;
    }

    /** Replaces {@code target} with exactly the given files of {@code source}. */
    private void replaceTree(Path source, List<Path> files, Path target, boolean openForContainer) throws IOException
    {
        deleteTree(target);
        Files.createDirectories(target);

        for (Path file : files) {
            Path destination = target.resolve(source.relativize(file).toString());
            Files.createDirectories(destination.getParent());

            try {
                Files.copy(file, destination, LinkOption.NOFOLLOW_LINKS, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AccessDeniedException e) {
                throw new IllegalArgumentException("\"" + source.relativize(file) + "\" cannot be read by KSFX - make the program folder readable (chmod -R a+rX)");
            }

            if (openForContainer) {
                openUp(destination, Files.isExecutable(file));
            }
        }

        if (openForContainer) {
            // The container user is not the KSFX user: it needs to enter the folders and read
            // (not write) the published state.
            try (Stream<Path> walk = Files.walk(target)) {
                for (Path dir : walk.filter(Files::isDirectory).collect(Collectors.toList())) {
                    openUp(dir, true);
                }
            }

            for (Path parent = target.getParent(); parent != null && !parent.getFileName().toString().equals("shared"); parent = parent.getParent()) {
                openUp(parent, true);
            }
        }
    }

    private void openUp(Path path, boolean executable)
    {
        try {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(executable ? "rwxr-xr-x" : "rw-r--r--"));
        } catch (Exception e) {
            // not a POSIX file system, or not ours to change - the run reports it if the program cannot be read
        }
    }

    private void deleteTree(Path tree) throws IOException
    {
        if (!Files.exists(tree, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }

        try {
            deleteTreePlain(tree);
        } catch (IOException e) {
            // Something in there belongs to the container user (an agent wrote into the published
            // folder) - remove it the way workspaces are removed.
            agenticDockerService.deleteTreeAsRoot(tree);
        }
    }

    private void deleteTreePlain(Path tree) throws IOException
    {
        if (Files.isSymbolicLink(tree) || !Files.isDirectory(tree, LinkOption.NOFOLLOW_LINKS)) {
            Files.delete(tree);
            return;
        }

        List<Path> entries;

        try (Stream<Path> walk = Files.walk(tree)) { // does not follow links
            entries = walk.sorted(Comparator.reverseOrder()).collect(Collectors.toList());
        }

        for (Path entry : entries) {
            Files.delete(entry);
        }
    }

    private Path publishedDirectory(Path projectRoot, Type type, String slug)
    {
        return projectRoot.resolve("shared").resolve(PUBLISHED_DIRECTORY).resolve(type.directory).resolve(slug);
    }

    public static String slugify(String name)
    {
        String slug = name == null ? "" : name.toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");

        return slug.length() > 60 ? slug.substring(0, 60).replaceAll("-+$", "") : slug;
    }

    /** Removes a program's published copy (and its Git folder) when its entry is deleted. Best effort. */
    public void remove(Project project, Type type, String slug, String gitPath, String who)
    {
        if (project == null || slug == null || !SLUG.matcher(slug).matches()) {
            return;
        }

        try {
            synchronized (lockFor(project, type, slug)) {
                AgenticConfig config = agenticConfigDAO.getAgenticConfig();
                Path projectRoot = agentWorkspaceService.resolveProjectWorkspace(project, config).toAbsolutePath().normalize();

                if (ActivityGitRepositoryService.hasGitPath(gitPath) && gitPath.equals(gitPath(type, slug)) && activityGitRepositoryService.isActive(project)) {
                    activityGitRepositoryService.sync(project);
                    deleteTree(activityGitRepositoryService.resolveProgramDirectory(project, gitPath));
                    activityGitRepositoryService.commitAndPush(project, "Delete " + (type == Type.REPORT ? "report" : "activity") + " program: " + slug + " (" + who + ")");
                }

                deleteTree(publishedDirectory(projectRoot, type, slug));

                // What its set-up installed belongs to the container user and goes with it; result
                // folders of earlier runs are swept after 30 days.
                Path cache = projectRoot.resolve(STATE_DIRECTORY).resolve("cache").resolve(type.directory + "-" + slug);

                if (Files.exists(cache, LinkOption.NOFOLLOW_LINKS)) {
                    deleteTree(cache);
                }

                Files.deleteIfExists(publishRecord(projectRoot, type, slug));
            }
        } catch (Exception e) {
            systemLogger.logMessage("PROGRAM", "Could not remove the published program " + type + "/" + slug, e);
        }
    }

    // ------------------------------------------------------------------ run

    public static class Outcome
    {
        public final int exitCode;
        public final boolean timedOut;
        public final String runKey;

        Outcome(int exitCode, boolean timedOut, String runKey)
        {
            this.exitCode = exitCode;
            this.timedOut = timedOut;
            this.runKey = runKey;
        }

        public boolean ok()
        {
            return exitCode == 0 && !timedOut;
        }
    }

    /**
     * Runs a published program once. Output goes line by line to {@code console} (already with
     * credential values blanked). The caller owns the result folder afterwards: read it with
     * {@link #readResultFile}/{@link #resultValues}, drop it with {@link #discardRun}.
     */
    public Outcome run(Project project, Type type, String slug, String gitPath, ProgramSpec spec,
                       Map<String, String> inputs, List<String> arguments, String runKey, Consumer<String> console) throws IOException
    {
        return run(project, type, slug, gitPath, spec, inputs, arguments, null, runKey, console);
    }

    /**
     * What a report program learns about the request it answers: KSFX_METHOD, KSFX_REMOTE_ADDRESS and,
     * for a posted form, the fields as KSFX_FORM (JSON) and KSFX_FORM_&lt;NAME&gt;. Field values are
     * visitor input - they travel as environment values only, never as part of a command.
     */
    public static Map<String, String> requestEnvironment(String method, String remoteAddress, Map<String, String[]> parameters)
    {
        Map<String, String> env = new LinkedHashMap<>();
        Map<String, String> form = new LinkedHashMap<>();
        int budget = 30000; // one environment value must stay well below the kernel's limit per string

        if (parameters != null) {
            for (Map.Entry<String, String[]> parameter : parameters.entrySet()) {
                String name = parameter.getKey();
                String value = parameter.getValue() != null && parameter.getValue().length > 0 && parameter.getValue()[0] != null ? parameter.getValue()[0] : "";

                if (name == null || name.isEmpty() || name.length() > 100 || form.size() >= 50) {
                    continue;
                }

                value = value.replace("\u0000", "");

                if (value.length() > budget) {
                    value = value.substring(0, budget);
                }

                budget -= value.length();
                form.put(name, value);

                if (ENV_NAME.matcher(name).matches()) {
                    env.put("KSFX_FORM_" + name.toUpperCase(), value);
                }
            }
        }

        try {
            env.put("KSFX_FORM", MAPPER.writeValueAsString(form));
        } catch (Exception e) {
            env.put("KSFX_FORM", "{}");
        }

        env.put("KSFX_METHOD", "POST".equalsIgnoreCase(method) ? "POST" : "GET");
        env.put("KSFX_REMOTE_ADDRESS", remoteAddress == null ? "" : remoteAddress.replaceAll("[^0-9A-Fa-f:.]", ""));

        return env;
    }

    public Outcome run(Project project, Type type, String slug, String gitPath, ProgramSpec spec,
                       Map<String, String> inputs, List<String> arguments, Map<String, String> requestEnvironment,
                       String runKey, Consumer<String> console) throws IOException
    {
        if (!available(project)) {
            throw new IOException("This program needs the workspace's container, and container isolation is switched off for this workspace.");
        }

        if (slug == null || !SLUG.matcher(slug).matches() || !RUN_KEY.matcher(runKey).matches()) {
            throw new IOException("Not a valid program");
        }

        if (spec == null || spec.command == null) {
            throw new IOException("This program has no description any more - publish it again.");
        }

        AgenticConfig config = agenticConfigDAO.getAgenticConfig();
        Path projectRoot = agentWorkspaceService.resolveProjectWorkspace(project, config).toAbsolutePath().normalize();
        Path published = publishedDirectory(projectRoot, type, slug);

        synchronized (lockFor(project, type, slug)) {
            refreshFromGit(project, type, slug, gitPath, published, console);

            if (!Files.isDirectory(published, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("The published program is missing (shared/" + PUBLISHED_DIRECTORY + "/" + type.directory + "/" + slug + ") - publish it again.");
            }
        }

        agenticDockerService.ensureContainer(project, config);

        String container = agenticDockerService.containerNameFor(project.getId());
        String user = agenticDockerService.containerUser();
        String programDirectory = containerDirectory(type, slug);
        String runDirectory = CONTAINER_WORKSPACE + "/" + STATE_DIRECTORY + "/runs/" + runKey;
        String cacheDirectory = CONTAINER_WORKSPACE + "/" + STATE_DIRECTORY + "/cache/" + type.directory + "-" + slug;

        Map<String, String> secrets = sharedSecrets(project);
        List<String> masks = secrets.values().stream().filter(v -> v != null && v.length() >= 4).sorted(Comparator.comparingInt(String::length).reversed()).collect(Collectors.toList());
        Consumer<String> masked = line -> console.accept(mask(line, masks));

        // Folders the program may write to belong to the agent user; old result folders go after 30 days.
        Map<String, String> prepareEnv = new LinkedHashMap<>();
        prepareEnv.put("KSFX_RUN_DIR", runDirectory);
        prepareEnv.put("KSFX_CACHE_DIR", cacheDirectory);
        prepareEnv.put("KSFX_USER", user);
        int prepared = exec(container, null, CONTAINER_WORKSPACE, prepareEnv,
                "mkdir -p \"$KSFX_RUN_DIR\" \"$KSFX_CACHE_DIR\" && chown \"$KSFX_USER\":\"$KSFX_USER\" \"$KSFX_RUN_DIR\" \"$KSFX_CACHE_DIR\" "
                        + "&& find \"$(dirname \"$KSFX_RUN_DIR\")\" -mindepth 1 -maxdepth 1 -mtime +30 -exec rm -rf {} + ; test -d \"$KSFX_RUN_DIR\"",
                60, null, masked);

        if (prepared != 0) {
            throw new IOException("Could not prepare the result folder in the container.");
        }

        Map<String, String> env = new LinkedHashMap<>(secrets);
        env.put("KSFX_RUN_KEY", runKey);
        env.put("KSFX_RESULT_DIR", runDirectory);
        env.put("KSFX_CACHE_DIR", cacheDirectory);
        env.put("KSFX_PROGRAM_DIR", programDirectory);
        env.put("KSFX_WORKSPACE_DIR", CONTAINER_WORKSPACE);
        env.put("KSFX_INPUTS", MAPPER.writeValueAsString(inputs == null ? Collections.emptyMap() : inputs));
        env.put("KSFX_ARGS", MAPPER.writeValueAsString(arguments == null ? Collections.emptyList() : arguments));

        if (requestEnvironment != null) {
            env.putAll(requestEnvironment);
        }

        if (inputs != null) {
            for (Map.Entry<String, String> input : inputs.entrySet()) {
                if (input.getKey() != null && ENV_NAME.matcher(input.getKey()).matches()) {
                    env.put("KSFX_INPUT_" + input.getKey().toUpperCase(), input.getValue() == null ? "" : input.getValue());
                }
            }
        }

        if (arguments != null) {
            for (int i = 0; i < arguments.size() && i < 20; i++) {
                env.put("KSFX_ARG_" + (i + 1), arguments.get(i) == null ? "" : arguments.get(i));
            }
        }

        if (spec.setup != null) {
            String wanted = setupFingerprint(published, spec.setup);
            Path marker = projectRoot.resolve(STATE_DIRECTORY).resolve("cache").resolve(type.directory + "-" + slug).resolve(".setup-done");

            if (!wanted.equals(readSmall(marker, projectRoot))) {
                masked.accept("[KSFX] Setting up: " + spec.setup);
                Map<String, String> setupEnv = new LinkedHashMap<>(env);
                setupEnv.put("KSFX_COMMAND", spec.setup);
                setupEnv.put("KSFX_TIMEOUT", String.valueOf(SETUP_TIMEOUT_SECONDS));
                setupEnv.put("KSFX_SETUP_FINGERPRINT", wanted);
                int setup = exec(container, user, programDirectory, setupEnv,
                        "umask 022; timeout -k 10 \"$KSFX_TIMEOUT\" bash -c \"$KSFX_COMMAND\" && printf %s \"$KSFX_SETUP_FINGERPRINT\" > \"$KSFX_CACHE_DIR/.setup-done\"",
                        SETUP_TIMEOUT_SECONDS + 30, runKey, masked);

                if (setup != 0) {
                    masked.accept("[KSFX] Setup did not work (exit " + setup + ").");
                    return new Outcome(setup, setup < 0, runKey);
                }
            }
        }

        int timeoutSeconds = (spec.timeoutMinutes == null ? 15 : spec.timeoutMinutes) * 60;
        env.put("KSFX_COMMAND", spec.command);
        env.put("KSFX_TIMEOUT", String.valueOf(timeoutSeconds));

        int exit = exec(container, user, programDirectory, env,
                "umask 022; exec timeout -k 10 \"$KSFX_TIMEOUT\" bash -c \"$KSFX_COMMAND\"",
                timeoutSeconds + 30, runKey, masked);
        boolean timedOut = exit < 0 || exit == 124 || exit == 137 || exit == 143; // killed by the watchdog, by timeout, or stopped by hand (KILL/TERM)

        if (timedOut) {
            masked.accept("[KSFX] Stopped: the program ran longer than " + (timeoutSeconds / 60) + " minutes, or it was stopped by hand.");
        }

        return new Outcome(exit, timedOut, runKey);
    }

    /** Git is the master: with Git sync on, the published folder is reset to the repository before every run. */
    private void refreshFromGit(Project project, Type type, String slug, String gitPath, Path published, Consumer<String> console)
    {
        if (!ActivityGitRepositoryService.hasGitPath(gitPath) || !gitPath.equals(gitPath(type, slug)) || !activityGitRepositoryService.isActive(project)) {
            return;
        }

        try {
            activityGitRepositoryService.sync(project);
            Path gitDirectory = activityGitRepositoryService.resolveProgramDirectory(project, gitPath);

            if (!Files.isDirectory(gitDirectory, LinkOption.NOFOLLOW_LINKS)) {
                console.accept("[KSFX] The program is not in the Git repository (" + gitPath + ") - running the last published copy.");
                return;
            }

            replaceTree(gitDirectory, collectFiles(gitDirectory), published, true);
        } catch (Exception e) {
            systemLogger.logMessage("PROGRAM", "Could not refresh program " + gitPath + " from Git, running the last published copy", e);
            console.accept("[KSFX] Could not read the program from Git - running the last published copy.");
        }
    }

    /**
     * The credentials a program gets: those of its workspace that are shared with all AI teammates.
     * Credentials limited to selected teammates are left out - any teammate can write a program,
     * so a program must not have more than every teammate has.
     */
    private Map<String, String> sharedSecrets(Project project)
    {
        Map<String, String> secrets = new LinkedHashMap<>();

        for (ProjectSecret secret : projectSecretDAO.getSecretsForProject(project.getId())) {
            String name = secret.getName();

            if (secret.getAgentAccess() == ProjectSecret.AgentAccess.ALL && name != null && ENV_NAME.matcher(name).matches()
                    && !name.startsWith("KSFX_") && !RESERVED_ENV.contains(name)) {
                secrets.put(name, secret.getValue() != null ? secret.getValue() : "");
            }
        }

        return secrets;
    }

    private static String mask(String line, List<String> masks)
    {
        for (String value : masks) {
            if (line.contains(value)) {
                line = line.replace(value, "•••");
            }
        }

        return line;
    }

    private String setupFingerprint(Path published, String setup) throws IOException
    {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(setup.getBytes(StandardCharsets.UTF_8));

            for (Path file : collectFiles(published)) {
                digest.update(published.relativize(file).toString().getBytes(StandardCharsets.UTF_8));
                digest.update(Files.readAllBytes(file));
            }

            StringBuilder hex = new StringBuilder();

            for (byte b : digest.digest()) {
                hex.append(String.format("%02x", b));
            }

            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    /**
     * Runs one bash script inside the container, in the calling thread, and returns its exit code
     * (-1 when it had to be killed for running over time). Values travel as environment variables
     * of the docker client ({@code -e NAME} without a value), so neither credentials nor the
     * command text show up in a process list or need shell quoting.
     */
    private int exec(String container, String user, String workDirectory, Map<String, String> env, String script,
                     int timeoutSeconds, String runKey, Consumer<String> console) throws IOException
    {
        List<String> command = new ArrayList<>(Arrays.asList("docker", "exec"));

        if (user != null) {
            command.add("-u");
            command.add(user);
        }

        command.add("-w");
        command.add(workDirectory);

        for (String name : env.keySet()) {
            command.add("-e");
            command.add(name);
        }

        command.add(container);
        command.add("bash");
        command.add(user != null ? "-lc" : "-c");
        command.add(script);

        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().putAll(env);
        builder.redirectErrorStream(true);
        builder.redirectInput(ProcessBuilder.Redirect.from(new java.io.File("/dev/null").exists() ? new java.io.File("/dev/null") : new java.io.File("NUL")));

        Process process = builder.start();
        boolean[] killed = {false};

        Thread watchdog = new Thread(() -> {
            try {
                if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                    killed[0] = true;

                    if (runKey != null) {
                        stop(container, runKey);
                    }

                    process.destroyForcibly();
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, "ksfx-program-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();

        int printed = 0;

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;

            while ((line = reader.readLine()) != null) {
                if (printed <= MAX_CONSOLE_CHARS) {
                    printed += line.length() + 1;
                    console.accept(printed > MAX_CONSOLE_CHARS ? "[KSFX] Output cut off here - it is longer than KSFX keeps." : line);
                }
            }
        } catch (IOException e) {
            // stream closed under us - the process was killed
        }

        try {
            process.waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        } finally {
            watchdog.interrupt();
        }

        return killed[0] ? -1 : process.exitValue();
    }

    /** Stops everything a run started: every process in the container that carries the run's key in its environment. */
    public void stop(Project project, String runKey)
    {
        if (project != null && runKey != null && RUN_KEY.matcher(runKey).matches()) {
            stop(agenticDockerService.containerNameFor(project.getId()), runKey);
        }
    }

    private void stop(String container, String runKey)
    {
        try {
            ProcessBuilder builder = new ProcessBuilder("docker", "exec", "-e", "KSFX_STOP_KEY", container, "bash", "-c",
                    "for p in /proc/[0-9]*; do if tr '\\0' '\\n' < \"$p/environ\" 2>/dev/null | grep -qx \"KSFX_RUN_KEY=$KSFX_STOP_KEY\"; then kill -TERM \"${p#/proc/}\" 2>/dev/null; fi; done; "
                            + "sleep 3; "
                            + "for p in /proc/[0-9]*; do if tr '\\0' '\\n' < \"$p/environ\" 2>/dev/null | grep -qx \"KSFX_RUN_KEY=$KSFX_STOP_KEY\"; then kill -KILL \"${p#/proc/}\" 2>/dev/null; fi; done; true");
            builder.environment().put("KSFX_STOP_KEY", runKey);
            builder.redirectErrorStream(true);
            builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            builder.start().waitFor(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            systemLogger.logMessage("PROGRAM", "Could not stop program run " + runKey, e);
        }
    }

    // ------------------------------------------------------------------ results

    private Path runDirectory(Project project, String runKey) throws IOException
    {
        if (runKey == null || !RUN_KEY.matcher(runKey).matches()) {
            throw new IOException("Not a valid run");
        }

        AgenticConfig config = agenticConfigDAO.getAgenticConfig();

        return agentWorkspaceService.resolveProjectWorkspace(project, config).toAbsolutePath().normalize()
                .resolve(STATE_DIRECTORY).resolve("runs").resolve(runKey);
    }

    /**
     * The plain files a run left directly in its result folder, by name. The folder belongs to the
     * program, so nothing in it is trusted: links are skipped, and the folder's real location has to
     * be where KSFX put it (a program could have swapped it for a link to somewhere on the server).
     */
    public Map<String, Long> resultFiles(Project project, String runKey)
    {
        Map<String, Long> files = new LinkedHashMap<>();

        try {
            Path directory = safeRunDirectory(project, runKey);

            if (directory == null) {
                return files;
            }

            try (Stream<Path> list = Files.list(directory)) {
                for (Path file : list.sorted().collect(Collectors.toList())) {
                    String name = file.getFileName().toString();

                    if (!name.startsWith(".") && !name.equals(MAIL_FILE) && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && files.size() < 100) {
                        files.put(name, Files.size(file));
                    }
                }
            }
        } catch (IOException e) {
            // unreadable result folder - nothing to show
        }

        return files;
    }

    public byte[] readResultFile(Project project, String runKey, String name) throws IOException
    {
        if (name == null || name.isEmpty() || name.startsWith(".") || name.contains("/") || name.contains("\\")) {
            throw new IOException("Not a result file");
        }

        Path directory = safeRunDirectory(project, runKey);

        if (directory == null) {
            throw new IOException("The run left no result folder.");
        }

        Path file = directory.resolve(name);

        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("The program did not write \"" + name + "\" into its result folder ($KSFX_RESULT_DIR).");
        }

        if (Files.size(file) > MAX_OUTPUT_BYTES) {
            throw new IOException("\"" + name + "\" is larger than " + (MAX_OUTPUT_BYTES / 1024 / 1024) + " MB.");
        }

        if (!file.toRealPath().equals(directory.toRealPath().resolve(name))) {
            throw new IOException("Not a result file");
        }

        return Files.readAllBytes(file);
    }

    private Path safeRunDirectory(Project project, String runKey) throws IOException
    {
        Path directory = runDirectory(project, runKey);

        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            return null;
        }

        AgenticConfig config = agenticConfigDAO.getAgenticConfig();
        Path projectRoot = agentWorkspaceService.resolveProjectWorkspace(project, config).toAbsolutePath().normalize();
        Path expected = projectRoot.toRealPath().resolve(STATE_DIRECTORY).resolve("runs").resolve(runKey);

        return directory.toRealPath().equals(expected) ? directory : null;
    }

    /**
     * What a run reports back as key/value results: the top-level entries of an optional
     * {@code result.json} in its result folder. Stored like the results of a Groovy activity.
     */
    public Map<String, String> resultValues(Project project, String runKey)
    {
        Map<String, String> values = new LinkedHashMap<>();

        try {
            Path directory = safeRunDirectory(project, runKey);

            if (directory == null || !Files.isRegularFile(directory.resolve("result.json"), LinkOption.NOFOLLOW_LINKS)) {
                return values;
            }

            JsonNode root = MAPPER.readTree(readResultFile(project, runKey, "result.json"));

            if (root != null && root.isObject()) {
                root.fields().forEachRemaining(field -> {
                    if (values.size() < 50 && field.getKey().length() <= 255) {
                        String value = field.getValue().isValueNode() ? field.getValue().asText() : field.getValue().toString();
                        values.put(field.getKey(), value.length() > 250 ? value.substring(0, 250) : value);
                    }
                });
            }
        } catch (Exception e) {
            // not readable JSON - the files are still there to open
        }

        return values;
    }

    private static final String MAIL_FILE = "mail.json";
    private static final int MAX_MAILS_PER_RUN = 3;
    private static final int MAX_RECIPIENTS_PER_MAIL = 10;
    private static final int MAX_ATTACHMENTS_PER_MAIL = 5;

    private List<String> recipients(JsonNode node, Map<String, String> byUserId)
    {
        List<String> addresses = new ArrayList<>();

        if (node != null && node.isTextual()) {
            node = MAPPER.createArrayNode().add(node.asText());
        }

        if (node != null && node.isArray()) {
            for (JsonNode recipient : node) {
                String wanted = recipient.asText("").trim();
                String address = wanted;

                if (wanted.toLowerCase().startsWith("user:")) {
                    address = byUserId.get(wanted.toLowerCase());

                    if (address == null) {
                        throw new IllegalArgumentException("\"" + wanted.replaceAll("[^A-Za-z0-9:]", "") + "\" is not a person of this workspace with a mail address.");
                    }
                }

                if (!address.isEmpty() && !addresses.contains(address)) {
                    addresses.add(address);
                }
            }
        }

        return addresses;
    }

    /**
     * A program has no way into KSFX, so it cannot send mail itself. Instead it may leave a
     * {@code mail.json} in its result folder - one mail or a list of up to three, each
     * {@code {"to":["user:3","name@firma.ch"],"subject":"...","body":"Markdown"}} - and KSFX sends it
     * after the run through the platform's mail service (daily limit included).
     * <p>
     * Recipients are free (Kejo, 2026-12-27): any address, or "user:ID" for a person of the
     * workspace. What bounds a program are the limits here (mails per run, recipients and
     * attachments per mail), the mail service's own checks and the platform's daily limit.
     * {@code "attachments":["liste.csv"]} names files of the run's result folder.
     * What was sent or refused is written to the run's console.
     */
    public void sendMail(Project project, Type type, String slug, String runKey, Consumer<String> console)
    {
        byte[] content;

        try {
            Path directory = safeRunDirectory(project, runKey);

            if (directory == null || !Files.isRegularFile(directory.resolve(MAIL_FILE), LinkOption.NOFOLLOW_LINKS)) {
                return;
            }

            content = readResultFile(project, runKey, MAIL_FILE);
        } catch (IOException e) {
            return;
        }

        List<JsonNode> mails = new ArrayList<>();

        try {
            JsonNode root = MAPPER.readTree(content);

            if (root != null && root.isArray()) {
                root.forEach(mails::add);
            } else if (root != null && root.isObject()) {
                mails.add(root);
            }
        } catch (Exception e) {
            console.accept("[KSFX] " + MAIL_FILE + " is not valid JSON - no mail sent.");
            return;
        }

        // "user:ID" stands for a person of the workspace; any other recipient is a plain address
        Map<String, String> byUserId = new LinkedHashMap<>();

        for (ch.ksfx.model.ProjectMembership membership : projectMembershipDAO.getMembershipsForProject(project.getId())) {
            if (membership.getUser() != null && membership.getUser().getEmail() != null && !membership.getUser().getEmail().trim().isEmpty()) {
                byUserId.put("user:" + membership.getUser().getId(), membership.getUser().getEmail().trim());
            }
        }

        int sent = 0;

        for (JsonNode mail : mails) {
            if (sent >= MAX_MAILS_PER_RUN) {
                console.accept("[KSFX] Mail not sent: a run may send at most " + MAX_MAILS_PER_RUN + " mails.");
                break;
            }

            List<String> to;
            List<String> cc;

            try {
                to = recipients(mail.get("to"), byUserId);
                cc = recipients(mail.get("cc"), byUserId);
            } catch (IllegalArgumentException e) {
                console.accept("[KSFX] Mail not sent: " + e.getMessage());
                continue;
            }

            if (to.isEmpty()) {
                console.accept("[KSFX] Mail not sent: \"to\" is missing.");
                continue;
            }

            if (to.size() + cc.size() > MAX_RECIPIENTS_PER_MAIL) {
                console.accept("[KSFX] Mail not sent: at most " + MAX_RECIPIENTS_PER_MAIL + " recipients per mail.");
                continue;
            }

            ch.ksfx.services.mail.MailService.MailRequest request = new ch.ksfx.services.mail.MailService.MailRequest();
            request.to = to;
            request.cc = cc;
            request.subject = mail.path("subject").asText("").replaceAll("[\\r\\n]+", " ").trim();
            request.markdownBody = mail.path("body").asText("");
            request.sourceLabel = "Program " + (type == Type.REPORT ? "report" : "activity") + " " + slug;
            request.project = project;

            // Attachments are files of this run's result folder, by name - read the same guarded way
            // as a download (plain file, directly in the folder, no links).
            String attachmentProblem = null;
            JsonNode attachments = mail.get("attachments");

            if (attachments != null && attachments.isTextual()) {
                attachments = MAPPER.createArrayNode().add(attachments.asText());
            }

            if (attachments != null && attachments.isArray()) {
                for (JsonNode attachment : attachments) {
                    String name = attachment.asText("").trim();

                    if (request.attachments.size() >= MAX_ATTACHMENTS_PER_MAIL) {
                        attachmentProblem = "at most " + MAX_ATTACHMENTS_PER_MAIL + " attachments per mail.";
                        break;
                    }

                    try {
                        if (name.equals(MAIL_FILE)) {
                            throw new IOException("not a result file");
                        }

                        request.attachments.add(new ch.ksfx.services.mail.MailService.Attachment(name, contentTypeFor(name).split(";")[0], readResultFile(project, runKey, name)));
                    } catch (IOException e) {
                        attachmentProblem = "attachment \"" + name.replaceAll("[\\r\\n]", " ") + "\" is not a file in the result folder ($KSFX_RESULT_DIR).";
                        break;
                    }
                }
            }

            if (attachmentProblem != null) {
                console.accept("[KSFX] Mail not sent: " + attachmentProblem);
                continue;
            }

            try {
                mailService.submit(request);
                sent++;
                console.accept("[KSFX] Mail queued for " + to.size() + " recipient(s).");
            } catch (ch.ksfx.services.mail.MailService.MailRejectedException e) {
                console.accept("[KSFX] Mail not sent: " + e.getMessage());
            } catch (Exception e) {
                systemLogger.logMessage("PROGRAM", "Mail of program " + slug + " failed", e);
                console.accept("[KSFX] Mail not sent.");
            }
        }
    }

    /** Removes a run's result folder (it belongs to the container user, so through the container). */
    public void discardRun(Project project, String runKey)
    {
        if (project == null || runKey == null || !RUN_KEY.matcher(runKey).matches()) {
            return;
        }

        try {
            ProcessBuilder builder = new ProcessBuilder("docker", "exec", "-e", "KSFX_RUN_DIR", agenticDockerService.containerNameFor(project.getId()),
                    "bash", "-c", "rm -rf \"$KSFX_RUN_DIR\"");
            builder.environment().put("KSFX_RUN_DIR", CONTAINER_WORKSPACE + "/" + STATE_DIRECTORY + "/runs/" + runKey);
            builder.redirectErrorStream(true);
            builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            builder.start().waitFor(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            // a leftover folder is swept by the 30-day clean-up of the next run
        }
    }

    private String readSmall(Path file, Path projectRoot)
    {
        try {
            if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.size(file) < 1024
                    && file.toRealPath().startsWith(projectRoot.toRealPath())) {
                return new String(Files.readAllBytes(file), StandardCharsets.UTF_8).trim();
            }
        } catch (IOException e) {
            // unreadable marker = set up again
        }

        return "";
    }

    /**
     * What an agent of an isolated workspace is told about programs - appended to its system prompt
     * (AgentTurnService), in the language of the other built-in sections.
     */
    public static String promptSection(String agentApiBaseUrl)
    {
        return "\nDu kannst Aktivitäten (Dienste, die etwas erledigen) und Berichte bauen, die Menschen danach ohne dich starten "
                + "und öffnen können - per Knopf, Formular oder Zeitplan in KSFX. Das sind gewöhnliche Programme in diesem Container, "
                + "in jeder Sprache. Groovy-Skripte gibt es in diesem Projekt nicht.\n"
                + "So gehst du vor:\n"
                + "1. Baue und teste das Programm in einem eigenen Ordner in deinem Arbeitsverzeichnis (z.B. code/monatsumsatz/).\n"
                + "2. Lege dort eine ksfx.json an: {\"name\":\"Monatsumsatz\",\"description\":\"ein Satz für Menschen\","
                + "\"command\":\"python3 main.py\",\"setup\":\"optional, z.B. pip install -r requirements.txt --target \\\"$KSFX_CACHE_DIR/lib\\\"\","
                + "\"timeoutMinutes\":15,\"inputs\":[{\"key\":\"monat\",\"label\":\"Monat\",\"type\":\"text|longtext|number|date|checkbox|select\","
                + "\"required\":true,\"defaultValue\":\"\",\"help\":\"optional\",\"options\":[\"nur bei select\"]}],"
                + "\"schedule\":\"optional, Quartz-Cron wie 0 0 7 * * ?\",\"output\":\"nur Berichte: Dateiname, Standard index.html\"}. "
                + "Pflicht sind name und command. inputs und schedule gelten nur für Aktivitäten; schedule wird nur beim ersten Veröffentlichen übernommen. "
                + "Läufe nach Zeitplan haben kein Formular und bekommen die defaultValue-Werte. Fehlt dann eine Pflichteingabe, startet KSFX das Programm nicht - "
                + "gib Pflichteingaben deshalb einen defaultValue, wenn das Programm nach Zeitplan laufen soll.\n"
                + "3. Veröffentliche per curl mit $KSFX_AGENT_TOKEN: POST " + agentApiBaseUrl + "/agentic/api/programs, JSON-Body: "
                + "{\"type\":\"activity|report\",\"path\":\"code/monatsumsatz\"} (path relativ zu deinem Arbeitsverzeichnis oder mit shared/ beginnend; "
                + "optional \"slug\"). KSFX übernimmt eine Kopie nach shared/ksfx/activities|reports/<slug>/ und legt den Eintrag an. "
                + "Erneutes Veröffentlichen mit demselben slug ersetzt das Programm und alle Angaben aus der ksfx.json (Name, Beschreibung, command, setup, inputs, Zeitlimit) - "
                + "nur der Zeitplan bleibt, wie Menschen ihn am Eintrag eingestellt haben. Menschen können ein Programm auch von Hand ändern (Code in Git, Angaben in KSFX): "
                + "Hat dein Veröffentlichen so etwas ersetzt, steht es in der Antwort im Feld \"warnings\" - übernimm dann deren Stand in deinen Ordner und veröffentliche erneut. "
                + "GET /agentic/api/programs listet die Programme des Projekts. "
                + "Bei HTTP 4xx steht im Feld \"error\", was zu ändern ist.\n"
                + "Was dein Programm beim Lauf bekommt (ausgeführt im veröffentlichten Ordner, als Benutzer dieses Containers):\n"
                + "- Eingaben als $KSFX_INPUT_<KEY> (Grossbuchstaben) und gesammelt als JSON in $KSFX_INPUTS; bei Berichten die Adressteile nach dem Berichtsnamen als $KSFX_ARG_1.. und $KSFX_ARGS.\n"
                + "- $KSFX_RESULT_DIR: Ordner für Ergebnisse. Aktivität: Dateien dort können Menschen herunterladen; eine result.json mit einfachen "
                + "Schlüssel/Wert-Paaren wird beim Lauf angezeigt. Bericht: schreibe genau die output-Datei dorthin (HTML, PDF, CSV, Bild ...).\n"
                + "- Berichte zusätzlich: $KSFX_METHOD (GET oder POST) und $KSFX_REMOTE_ADDRESS; schickt jemand ein Formular an die Adresse des Berichts (POST), stehen die Felder als JSON in $KSFX_FORM "
                + "und einzeln als $KSFX_FORM_<NAME>. Das sind Eingaben von Besuchern: nie in Befehle oder HTML einsetzen, ohne sie zu prüfen bzw. zu maskieren. Eine Antwort auf POST wird nie zwischengespeichert.\n"
                + "- Mail: Ein Programm kann nicht selbst mailen. Schreibe eine mail.json in $KSFX_RESULT_DIR: {\"to\":[\"name@firma.ch\",\"user:3\"],\"cc\":[],\"subject\":\"...\",\"body\":\"Markdown\",\"attachments\":[\"liste.csv\"]} "
                + "(oder eine Liste mit höchstens 3 Mails). KSFX verschickt sie nach dem Lauf über den Mail-Account der Plattform (Tageslimit der Plattform gilt). Empfänger: Adressen oder \"user:{id}\" für Mitglieder dieses Projekts, "
                + "höchstens 10 pro Mail; attachments sind Dateinamen aus $KSFX_RESULT_DIR (höchstens 5, zusammen 10 MB). Ob es geklappt hat, steht im Protokoll des Laufs, das Programm erfährt es nicht. "
                + "Lass nie einen Besucher bestimmen, an wen eine Mail geht - Empfänger gehören fest ins Programm oder in dessen Daten.\n"
                + "- $KSFX_CACHE_DIR: bleibt zwischen Läufen erhalten - installierte Pakete gehören dorthin, nicht in den Programmordner.\n"
                + "- Die Secrets des Projekts, die für alle Agenten freigegeben sind, als Umgebungsvariablen. Auf einzelne Agenten beschränkte Secrets bekommt ein Programm nicht.\n"
                + "- Ausgabe auf der Konsole ist das Protokoll des Laufs; Rückgabewert 0 heisst geklappt, alles andere gilt als Fehler.\n"
                + "Regeln: Ändere nichts direkt unter shared/ksfx/ - dort liegt der veröffentlichte Stand, er wird überschrieben (mit Git-Sync vor jedem Lauf aus Git). "
                + "Ein Programm darf höchstens 500 Dateien und 20 MB haben, keine Links enthalten und keine Ordner namens target, build, dist, out oder vendor; "
                + "node_modules, venv und Caches werden nicht übernommen. Eine Berichtsseite muss für sich allein funktionieren (Stil, Skripte und Bilder eingebettet): "
                + "sie wird abgeschottet angezeigt und kann weder weitere Dateien des Programms noch KSFX selbst abrufen. "
                + "Ein Programm läuft ohne dich: Es darf keine Rückfragen stellen und muss mit einer klaren Meldung enden, wenn etwas fehlt.\n";
    }

    public static String contentTypeFor(String fileName)
    {
        String name = fileName == null ? "" : fileName.toLowerCase();

        if (name.endsWith(".html") || name.endsWith(".htm")) return "text/html; charset=utf-8";
        if (name.endsWith(".txt") || name.endsWith(".log") || name.endsWith(".md")) return "text/plain; charset=utf-8";
        if (name.endsWith(".csv")) return "text/csv; charset=utf-8";
        if (name.endsWith(".json")) return "application/json";
        if (name.endsWith(".pdf")) return "application/pdf";
        if (name.endsWith(".png")) return "image/png";
        if (name.endsWith(".jpg") || name.endsWith(".jpeg")) return "image/jpeg";
        if (name.endsWith(".gif")) return "image/gif";
        if (name.endsWith(".webp")) return "image/webp";
        if (name.endsWith(".svg")) return "image/svg+xml";
        if (name.endsWith(".xlsx")) return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        if (name.endsWith(".docx")) return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        if (name.endsWith(".zip")) return "application/zip";

        return "application/octet-stream";
    }
}
