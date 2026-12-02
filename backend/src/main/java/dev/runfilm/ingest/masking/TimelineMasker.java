package dev.runfilm.ingest.masking;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import dev.runfilm.ingest.git.GitCommit;
import dev.runfilm.ingest.git.GitFileChange;
import dev.runfilm.ingest.timeline.EventDetail;
import dev.runfilm.ingest.timeline.EventSource;
import dev.runfilm.ingest.timeline.EventType;
import dev.runfilm.ingest.timeline.TimelineEvent;
import org.springframework.stereotype.Component;

/**
 * 파서가 만든 세션 이벤트와 커밋을 저장·탐지·공개하기 전에 가린다.
 *
 * <p>.env 파일은 키 이름과 상관없이 모든 값을 가린다. 다음이 해당한다:
 * <ul>
 *   <li>경로가 .env 파일인 Write/Edit 내용, 커밋 patch</li>
 *   <li>.env 파일을 읽은 명령·도구(예: {@code cat .env}, Read .env)의 결과 출력</li>
 * </ul>
 */
@Component
public class TimelineMasker {

    /** .env, .env.local, prod.env 등 */
    private static final Pattern ENV_FILE = Pattern.compile("(?i)(?:^|[/\\\\])(?:\\.env(?:\\.[\\w.-]+)?|[\\w.-]+\\.env)$");
    /** 명령이나 도구 입력이 .env 파일을 가리키는지 */
    private static final Pattern ENV_REFERENCE = Pattern.compile(
            "(?i)(?:^|[\\s\"'/\\\\=:(])(?:\\.env(?:\\.[\\w-]+)?|[\\w-]+\\.env)(?=$|[\\s\"'/\\\\,;)])");

    private final SecretMasker masker = new SecretMasker();

    public record Masked(List<TimelineEvent> sessionEvents, List<GitCommit> commits) {
    }

    /**
     * 분석에서 쓰는 진입점. 두 번 훑는다.
     * <ol>
     *   <li>규칙으로 가리면서 가린 값을 기억한다 (세션 이벤트, 커밋 모두).</li>
     *   <li>기억한 값이 다른 곳에 그대로 남아 있으면 지운다. 규칙이 못 잡는 자리(요약 문장 중간, 다른 명령의 인자)를 막는다.
     *       홈 경로·이메일에서 본 사람 이름도 맨 단어로 나오면 지운다 (예: {@code whoami} 출력).</li>
     * </ol>
     */
    public Masked maskAll(List<TimelineEvent> sessionEvents, List<GitCommit> commits, MaskingReport report) {
        List<TimelineEvent> events = maskSessionEvents(sessionEvents, report);
        List<GitCommit> maskedCommits = maskCommits(commits, report);
        Pattern known = alternation(report.secretValues(), false);
        Pattern identities = alternation(report.identities(), true);
        if (known == null && identities == null) {
            return new Masked(events, maskedCommits);
        }
        java.util.function.UnaryOperator<String> scrub =
                s -> masker.scrubIdentities(masker.scrubKnown(s, known, report), identities, report);

        List<TimelineEvent> scrubbedEvents = new ArrayList<>(events.size());
        for (TimelineEvent event : events) {
            Map<String, Object> attributes = new LinkedHashMap<>();
            ((EventDetail.Session) event.detail()).attributes().forEach((key, value) ->
                    attributes.put(key, value instanceof String s ? scrub.apply(s) : value));
            scrubbedEvents.add(TimelineEvent.session(event.occurredAt(), event.sessionId(), event.type(),
                    scrub.apply(event.summary()), scrub.apply(event.filePath()), attributes));
        }
        List<GitCommit> scrubbedCommits = new ArrayList<>(maskedCommits.size());
        for (GitCommit commit : maskedCommits) {
            List<GitFileChange> files = commit.files().stream()
                    .map(f -> new GitFileChange(f.changeType(), f.path(), f.oldPath(), f.insertions(), f.deletions(),
                            f.binary(), scrub.apply(f.patch()), f.patchTruncated()))
                    .toList();
            scrubbedCommits.add(new GitCommit(commit.sha(), commit.parentShas(), commit.authorName(),
                    commit.authoredAt(), commit.committedAt(), commit.zoneOffset(),
                    scrub.apply(commit.message()), files, commit.newRoutes(), commit.removedRoutes()));
        }
        return new Masked(scrubbedEvents, scrubbedCommits);
    }

    /**
     * 긴 값부터 맞추도록 길이 역순으로 묶는다 (짧은 값이 긴 값의 일부만 가리는 것을 막는다).
     *
     * @param wholeWord true면 다른 낱말의 일부는 건드리지 않고 대소문자를 무시한다 (사람 이름용)
     */
    private static Pattern alternation(Set<String> values, boolean wholeWord) {
        if (values.isEmpty()) {
            return null;
        }
        String joined = values.stream()
                .sorted(java.util.Comparator.comparingInt(String::length).reversed())
                .map(Pattern::quote)
                .collect(java.util.stream.Collectors.joining("|"));
        return wholeWord
                ? Pattern.compile("(?<![\\w.-])(?:" + joined + ")(?![\\w-])", Pattern.CASE_INSENSITIVE)
                : Pattern.compile(joined);
    }

    public List<TimelineEvent> maskSessionEvents(List<TimelineEvent> events, MaskingReport report) {
        Set<String> envToolUses = new HashSet<>();
        List<TimelineEvent> masked = new ArrayList<>(events.size());
        for (TimelineEvent event : events) {
            if (event.source() != EventSource.SESSION || !(event.detail() instanceof EventDetail.Session session)) {
                throw new IllegalArgumentException("세션 이벤트만 받습니다");
            }
            Map<String, Object> attributes = session.attributes();
            Object toolUseId = attributes.get("toolUseId");
            boolean envFile = isEnvFile(event.filePath());
            if (toolUseId != null && event.type() != EventType.TOOL_RESULT && (envFile || referencesEnvFile(attributes))) {
                envToolUses.add(toolUseId.toString());
            }
            boolean envOutput = event.type() == EventType.TOOL_RESULT && toolUseId != null
                    && envToolUses.contains(toolUseId.toString());

            Map<String, Object> maskedAttributes = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : attributes.entrySet()) {
                Object value = entry.getValue();
                if (value instanceof String text) {
                    boolean envContent = (envFile && isFileContentKey(entry.getKey()))
                            || (envOutput && entry.getKey().equals("output"));
                    value = envContent ? masker.maskEnvFile(text, report) : masker.mask(text, report);
                }
                maskedAttributes.put(entry.getKey(), value);
            }
            masked.add(TimelineEvent.session(
                    event.occurredAt(),
                    event.sessionId(),
                    event.type(),
                    masker.mask(event.summary(), report),
                    masker.mask(event.filePath(), report),
                    maskedAttributes));
        }
        return masked;
    }

    public List<GitCommit> maskCommits(List<GitCommit> commits, MaskingReport report) {
        List<GitCommit> masked = new ArrayList<>(commits.size());
        for (GitCommit commit : commits) {
            List<GitFileChange> files = new ArrayList<>(commit.files().size());
            for (GitFileChange file : commit.files()) {
                String patch = file.patch();
                if (patch != null) {
                    patch = isEnvFile(file.path()) || isEnvFile(file.oldPath())
                            ? masker.maskEnvFile(patch, report)
                            : masker.mask(patch, report);
                }
                files.add(new GitFileChange(file.changeType(), file.path(), file.oldPath(), file.insertions(),
                        file.deletions(), file.binary(), patch, file.patchTruncated()));
            }
            masked.add(new GitCommit(commit.sha(), commit.parentShas(), commit.authorName(), commit.authoredAt(),
                    commit.committedAt(), commit.zoneOffset(), masker.mask(commit.message(), report), files,
                    commit.newRoutes(), commit.removedRoutes()));
        }
        return masked;
    }

    static boolean isEnvFile(String path) {
        return path != null && ENV_FILE.matcher(path).find();
    }

    private static boolean referencesEnvFile(Map<String, Object> attributes) {
        for (String key : List.of("command", "input")) {
            if (attributes.get(key) instanceof String text && ENV_REFERENCE.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isFileContentKey(String key) {
        return key.equals("content") || key.equals("oldString") || key.equals("newString");
    }
}
