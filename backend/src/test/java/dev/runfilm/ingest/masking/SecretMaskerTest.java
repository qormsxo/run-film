package dev.runfilm.ingest.masking;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class SecretMaskerTest {

    // 테스트용 가짜 값. 실제 서비스 형식만 흉내 낸다.
    static final String GITHUB = "ghp_" + "a1B2c3D4e5F6g7H8i9J0k1L2m3N4o5P6q7R8";
    static final String ANTHROPIC = "sk-ant-" + "api03-AbCdEfGhIjKlMnOpQrStUvWxYz0123456789";
    static final String OPENAI = "sk-proj-" + "AbCdEfGhIjKlMnOpQrStUvWx";
    static final String AWS = "AKIA" + "IOSFODNN7EXAMPLE";
    static final String JWT = "eyJhbGciOiJIUzI1NiJ9" + ".eyJzdWIiOiIxMjM0NTY3ODkwIn0" + ".dozjgNryP4J3jVmNHl0w5N_XgL0n3I9PlFUP0THsR8U";

    final SecretMasker masker = new SecretMasker();

    String mask(String text) {
        return masker.mask(text, new MaskingReport());
    }

    @Test
    void DB가_받지_못하는_빈_글자를_지우고_그_사이에_숨은_토큰도_가린다() {
        String nul = String.valueOf((char) 0);

        assertThat(mask("wsl" + nul + " 출력")).isEqualTo("wsl 출력");
        assertThat(mask(String.join(nul, GITHUB.split("")))).isEqualTo("[MASKED:GITHUB_TOKEN]");
        assertThat(masker.maskEnvFile("A" + nul + "=1", new MaskingReport())).doesNotContain(nul);
    }

    @Nested
    class 형식이_정해진_토큰 {

        @ParameterizedTest
        @CsvSource(delimiter = '|', quoteCharacter = '"', textBlock = """
                export GH=__GITHUB__                         | GITHUB_TOKEN
                client = Anthropic(api_key=__ANTHROPIC__)    | ANTHROPIC_API_KEY
                curl -H 'x-key: __OPENAI__' https://api      | OPENAI_API_KEY
                aws configure set id __AWS__                 | AWS_ACCESS_KEY
                token은 __JWT__ 입니다                         | JWT
                """)
        void 알려진_형식의_토큰을_종류별로_가린다(String template, String type) {
            String secret = template
                    .replace("__GITHUB__", GITHUB).replace("__ANTHROPIC__", ANTHROPIC)
                    .replace("__OPENAI__", OPENAI).replace("__AWS__", AWS).replace("__JWT__", JWT);
            MaskingReport report = new MaskingReport();

            String masked = masker.mask(secret, report);

            assertThat(masked).contains("[MASKED:" + type + "]")
                    .doesNotContain(GITHUB).doesNotContain(ANTHROPIC).doesNotContain(OPENAI)
                    .doesNotContain(AWS).doesNotContain(JWT);
            assertThat(report.counts()).containsKey(type);
        }

        @Test
        void 개인키_블록_전체를_가린다() {
            String text = """
                    키 파일:
                    -----BEGIN OPENSSH PRIVATE KEY-----
                    b3BlbnNzaC1rZXktdjEAAAAABG5vbmUAAAAEbm9uZQAAAAAAAAABAAAAMwAAAAtzc2gtZW
                    QyNTUxOQAAACDx
                    -----END OPENSSH PRIVATE KEY-----
                    끝""";

            assertThat(mask(text)).isEqualTo("키 파일:\n[MASKED:PRIVATE_KEY]\n끝");
        }

        @Test
        void 잘려서_끝_줄이_없는_개인키도_가린다() {
            assertThat(mask("-----BEGIN RSA PRIVATE KEY-----\nMIIEow")).isEqualTo("[MASKED:PRIVATE_KEY]");
        }

        @Test
        void Bearer_토큰과_URL_비밀번호와_쿼리_파라미터를_가린다() {
            assertThat(mask("curl -H \"Authorization: Bearer abcdef1234567890xyz\""))
                    .isEqualTo("curl -H \"Authorization: Bearer [MASKED:BEARER_TOKEN]\"");
            assertThat(mask("DATABASE_URL=postgres://app:s3cr3t-pw@db:5432/app"))
                    .doesNotContain("s3cr3t-pw").contains("postgres://app:");
            assertThat(mask("jdbc:postgresql://db/app?user=app&password=hunter22&ssl=true"))
                    .isEqualTo("jdbc:postgresql://db/app?user=app&password=[MASKED:QUERY_SECRET]&ssl=true");
        }

        @Test
        void 명령행_비밀_옵션을_가리되_셸_변수는_남긴다() {
            assertThat(mask("mysql --password=hunter22 -u root")).isEqualTo("mysql --password=[MASKED:CLI_SECRET] -u root");
            assertThat(mask("gh auth login --token abcdefgh123")).isEqualTo("gh auth login --token [MASKED:CLI_SECRET]");
            assertThat(mask("deploy --token $DEPLOY_TOKEN")).isEqualTo("deploy --token $DEPLOY_TOKEN");
        }
    }

    @Nested
    class 키_이름으로_찾기 {

        @Test
        void 따옴표로_감싼_비밀값_리터럴을_가린다() {
            assertThat(mask("{\"api_key\": \"abcd1234efgh\", \"name\": \"demo\"}"))
                    .isEqualTo("{\"api_key\": \"[MASKED:SECRET_LITERAL]\", \"name\": \"demo\"}");
            assertThat(mask("String password = \"hunter22\";"))
                    .isEqualTo("String password = \"[MASKED:SECRET_LITERAL]\";");
            assertThat(mask("clientSecret: 'xyz-9876-abc'")).contains("[MASKED:SECRET_LITERAL]");
        }

        @Test
        void 설정_파일_형식의_비밀값을_가린다() {
            String config = """
                    spring:
                      datasource:
                        password: superSecret99
                    JWT_SECRET=change-me-please
                    export STRIPE_API_KEY=abc123def456
                    """;

            String masked = mask(config);

            assertThat(masked).doesNotContain("superSecret99", "change-me-please", "abc123def456");
            assertThat(masked).contains("password: [MASKED:SECRET_ASSIGNMENT]", "JWT_SECRET=[MASKED:SECRET_ASSIGNMENT]");
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "String password = request.password();",
                "this.token = tokenProvider.create(user);",
                "if (password == null) return;",
                "password: ${DB_PASSWORD:runfilm}",
                "max-tokens: 4000",
                "use-token: true",
                "\"password\": \"${PASSWORD}\"",
                "private final TokenService tokenService;",
                "@RequestMapping(\"/api/tokens\")",
        })
        void 비밀값이_아닌_코드와_자리표시자는_남긴다(String code) {
            assertThat(mask(code)).isEqualTo(code);
        }
    }

    @Nested
    class 개인_정보 {

        @Test
        void 이메일을_가린다() {
            assertThat(mask("작성자: someone.dev+tag@example.co.kr 입니다"))
                    .isEqualTo("작성자: [MASKED:EMAIL] 입니다");
        }

        @Test
        void 어노테이션과_데코레이터는_이메일로_보지_않는다() {
            String code = "@RestController\n@app.get(\"/x\")\nimport x from '@types/node'";
            assertThat(mask(code)).isEqualTo(code);
        }

        @Test
        void 홈_디렉터리의_사용자_이름을_가린다() {
            assertThat(mask("C:\\Users\\hong\\AppData\\Local\\Temp\\a.txt"))
                    .isEqualTo("C:\\Users\\[USER]\\AppData\\Local\\Temp\\a.txt");
            assertThat(mask("C:/Users/hong/.claude/projects")).isEqualTo("C:/Users/[USER]/.claude/projects");
            assertThat(mask("cd /home/hong/work && ls /Users/kim/Desktop"))
                    .isEqualTo("cd /home/[USER]/work && ls /Users/[USER]/Desktop");
            // JSON 문자열 안의 이스케이프된 경로
            assertThat(mask("{\"file_path\":\"C:\\\\Users\\\\hong\\\\x.txt\"}"))
                    .isEqualTo("{\"file_path\":\"C:\\\\Users\\\\[USER]\\\\x.txt\"}");
        }

        @Test
        void Git_Bash와_WSL_경로의_사용자_이름도_가린다() {
            // 실제 세션 로그에서 새던 형식
            assertThat(mask("ls ~/.claude && cat /c/Users/hong/.gitconfig /mnt/c/Users/kim/a.txt"))
                    .isEqualTo("ls ~/.claude && cat /c/Users/[USER]/.gitconfig /mnt/c/Users/[USER]/a.txt");
        }

        @Test
        void ls_출력의_소유자와_그룹을_가린다() {
            // 실제 세션 로그에서 새던 형식: Git Bash의 ls -la 출력
            String output = "total 4\ndrwxr-xr-x 1 hong 197609 0 Dec  2 09:39 .\n-rw-r--r-- 1 hong staff 12 Dec  2 a.txt";

            assertThat(mask(output)).isEqualTo(
                    "total 4\ndrwxr-xr-x 1 [USER] [GROUP] 0 Dec  2 09:39 .\n-rw-r--r-- 1 [USER] [GROUP] 12 Dec  2 a.txt");
            // JSON 문자열로 한 번 더 감싸져 줄바꿈이 \n 두 글자인 경우
            assertThat(mask("content: 'Exit code 2\\ntotal 4\\ndrwxr-xr-x 1 hong 197609 0 Dec  2 .'"))
                    .isEqualTo("content: 'Exit code 2\\ntotal 4\\ndrwxr-xr-x 1 [USER] [GROUP] 0 Dec  2 .'");
            // 권한 문자열처럼 보이지 않는 일반 문장은 그대로
            assertThat(mask("drwxr-xr-x 권한이 필요합니다")).isEqualTo("drwxr-xr-x 권한이 필요합니다");
        }
    }

    @Nested
    class env_파일 {

        @Test
        void 키_이름과_상관없이_모든_값을_가린다() {
            String env = """
                    # 로컬 설정
                    DB_HOST=localhost
                    DB_PASSWORD=hunter22
                    export FEATURE_FLAG=on
                    EMPTY=
                    """;
            MaskingReport report = new MaskingReport();

            String masked = masker.maskEnvFile(env, report);

            assertThat(masked).isEqualTo("""
                    # 로컬 설정
                    DB_HOST=[MASKED:ENV_VALUE]
                    DB_PASSWORD=[MASKED:ENV_VALUE]
                    export FEATURE_FLAG=[MASKED:ENV_VALUE]
                    EMPTY=
                    """);
            assertThat(report.counts()).containsEntry("ENV_VALUE", 3);
            assertThat(report.total()).isEqualTo(3);
        }

        @Test
        void diff_줄의_값도_가린다() {
            String patch = "@@ -1,2 +1,2 @@\n DB_HOST=localhost\n-API_KEY=old-value\n+API_KEY=new-value";

            assertThat(masker.maskEnvFile(patch, new MaskingReport()))
                    .isEqualTo("@@ -1,2 +1,2 @@\n DB_HOST=[MASKED:ENV_VALUE]\n-API_KEY=[MASKED:ENV_VALUE]\n+API_KEY=[MASKED:ENV_VALUE]");
        }
    }

    @Test
    void 가린_건수를_종류별로_센다() {
        MaskingReport report = new MaskingReport();

        masker.mask(GITHUB + " " + GITHUB + " a@b.io", report);

        assertThat(report.counts()).containsEntry("GITHUB_TOKEN", 2).containsEntry("EMAIL", 1);
        assertThat(report.total()).isEqualTo(3);
    }

    @Test
    void null과_빈_문자열은_그대로() {
        assertThat(mask(null)).isNull();
        assertThat(mask("")).isEmpty();
    }
}
