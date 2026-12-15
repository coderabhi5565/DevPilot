package devPilot.backend.services.indexing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;

class CodeChunkerTest {

    private static final Pattern HEADER = Pattern.compile("^// File: (.*) \\(lines (\\d+)-(\\d+)\\)\\n");

    private final CodeChunker chunker = new CodeChunker(400, 50, new CodeFileFilter());

    // ---------- helpers ----------

    private static List<String> linesOf(String content) {
        String normalized = content.replace("\r\n", "\n");
        List<String> lines = new ArrayList<>(List.of(normalized.split("\n", -1)));
        if (!lines.isEmpty() && lines.get(lines.size() - 1).isEmpty()) {
            lines.remove(lines.size() - 1);
        }
        return lines;
    }

    private static String body(Document doc) {
        Matcher m = HEADER.matcher(doc.getText());
        assertThat(m.find()).as("header present in: %s", doc.getText()).isTrue();
        return doc.getText().substring(m.end());
    }

    private static int startLine(Document doc) {
        return (Integer) doc.getMetadata().get("startLine");
    }

    private static int endLine(Document doc) {
        return (Integer) doc.getMetadata().get("endLine");
    }

    /** Asserts chunks cover lines 1..lineCount with no gaps and no overlaps. */
    private static void assertContiguous(List<Document> chunks, int lineCount) {
        assertThat(chunks).isNotEmpty();
        assertThat(startLine(chunks.get(0))).isEqualTo(1);
        for (int i = 1; i < chunks.size(); i++) {
            assertThat(startLine(chunks.get(i)))
                    .as("chunk %d start follows chunk %d end", i, i - 1)
                    .isEqualTo(endLine(chunks.get(i - 1)) + 1);
        }
        assertThat(endLine(chunks.get(chunks.size() - 1))).isEqualTo(lineCount);
    }

    private static Document chunkContaining(List<Document> chunks, String needle) {
        return chunks.stream()
                .filter(d -> d.getText().contains(needle))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no chunk contains: " + needle));
    }

    private static String pythonFileWithManyBlocks() {
        StringBuilder sb = new StringBuilder();
        sb.append("import os\nimport sys\n\n");
        int blockNo = 0;
        while (sb.toString().split("\n", -1).length - 1 < 200) {
            if (blockNo % 3 == 2) {
                sb.append("class Widget").append(blockNo).append(":\n");
                sb.append("    \"\"\"Widget ").append(blockNo).append(".\"\"\"\n");
                sb.append("    def run(self, value):\n");
                sb.append("        return value * ").append(blockNo).append("\n");
                sb.append("        # padding comment for widget\n");
                sb.append("\n\n");
            } else {
                sb.append("def compute_").append(blockNo).append("(a, b):\n");
                sb.append("    total = a + b\n");
                sb.append("    for i in range(").append(blockNo + 1).append("):\n");
                sb.append("        total += i\n");
                sb.append("    return total\n");
                sb.append("\n\n");
            }
            blockNo++;
        }
        return sb.toString();
    }

    private static String goFileWithManyFuncs() {
        StringBuilder sb = new StringBuilder();
        sb.append("package main\n\nimport \"fmt\"\n\n");
        for (int i = 0; i < 12; i++) {
            sb.append("// Handler").append(i).append(" does work.\n");
            sb.append("func Handler").append(i).append("(x int) int {\n");
            sb.append("\ty := x * ").append(i).append("\n");
            sb.append("\tfmt.Println(\"value\", y)\n");
            sb.append("\treturn y + ").append(i).append("\n");
            sb.append("}\n\n");
        }
        return sb.toString();
    }

    // ---------- metadata ----------

    @Test
    void chunksCarryExpectedMetadataInOrder() {
        List<Document> chunks = chunker.chunkFile("repo-1", "pkg/app.py", pythonFileWithManyBlocks());

        assertThat(chunks).hasSizeGreaterThan(1);
        for (int i = 0; i < chunks.size(); i++) {
            Document d = chunks.get(i);
            assertThat(d.getMetadata().get("repoId")).isEqualTo("repo-1");
            assertThat(d.getMetadata().get("filePath")).isEqualTo("pkg/app.py");
            assertThat(d.getMetadata().get("language")).isEqualTo("py");
            assertThat(d.getMetadata().get("chunkIndex")).isEqualTo(i);
            assertThat(d.getMetadata().get("startLine")).isInstanceOf(Integer.class);
            assertThat(d.getMetadata().get("endLine")).isInstanceOf(Integer.class);
            assertThat(startLine(d)).isGreaterThanOrEqualTo(1);
            assertThat(endLine(d)).isGreaterThanOrEqualTo(startLine(d));
        }
    }

    // ---------- coverage / contiguity ----------

    @Test
    void pythonChunksCoverFileContiguously() {
        String content = pythonFileWithManyBlocks();
        List<String> lines = linesOf(content);
        assertThat(lines.size()).isGreaterThanOrEqualTo(200);

        List<Document> chunks = chunker.chunkFile("r", "app.py", content);

        assertContiguous(chunks, lines.size());
    }

    @Test
    void goChunksCoverFileContiguously() {
        String content = goFileWithManyFuncs();
        List<String> lines = linesOf(content);

        List<Document> chunks = chunker.chunkFile("r", "main.go", content);

        assertThat(chunks).hasSizeGreaterThan(1);
        assertContiguous(chunks, lines.size());
    }

    @Test
    void headerMatchesMetadataAndBodyEqualsOriginalLines() {
        for (String[] fixture : new String[][] {
                {"app.py", pythonFileWithManyBlocks()},
                {"main.go", goFileWithManyFuncs()}}) {
            List<String> lines = linesOf(fixture[1]);
            List<Document> chunks = chunker.chunkFile("r", fixture[0], fixture[1]);

            for (Document d : chunks) {
                Matcher m = HEADER.matcher(d.getText());
                assertThat(m.find()).isTrue();
                assertThat(m.group(1)).isEqualTo(fixture[0]);
                assertThat(Integer.parseInt(m.group(2))).isEqualTo(startLine(d));
                assertThat(Integer.parseInt(m.group(3))).isEqualTo(endLine(d));

                String expectedBody = String.join("\n", lines.subList(startLine(d) - 1, endLine(d)));
                assertThat(body(d)).isEqualTo(expectedBody);
            }
        }
    }

    // ---------- boundaries ----------

    @Test
    void secondFunctionStartsNewChunkIncludingItsCommentAbove() {
        String first = "def first_function(x):\n    return '" + "a".repeat(280) + "'\n";
        String second = "# Second function, documented above.\n"
                + "def second_function(y):\n    return '" + "b".repeat(280) + "'\n";
        String content = first + "\n" + second;

        List<Document> chunks = chunker.chunkFile("r", "m.py", content);

        assertThat(chunks).hasSize(2);
        Document secondChunk = chunkContaining(chunks, "def second_function");
        assertThat(secondChunk.getText()).doesNotContain("def first_function");
        assertThat(body(secondChunk)).startsWith("# Second function, documented above.\n");
        assertThat(startLine(secondChunk)).isEqualTo(4); // comment line is line 4
        assertThat(endLine(chunkContaining(chunks, "def first_function"))).isEqualTo(3);
    }

    @Test
    void decoratorStaysWithItsDefinition() {
        String first = "def first_function(x):\n    return '" + "a".repeat(280) + "'\n";
        String second = "@app.route(\"/\")\n"
                + "def index():\n    return '" + "b".repeat(280) + "'\n";
        String content = first + "\n" + second;

        List<Document> chunks = chunker.chunkFile("r", "views.py", content);

        assertThat(chunks).hasSize(2);
        Document indexChunk = chunkContaining(chunks, "def index");
        assertThat(indexChunk.getText()).contains("@app.route(\"/\")");
        assertThat(body(indexChunk)).startsWith("@app.route(\"/\")\n");
        assertThat(startLine(indexChunk)).isEqualTo(4); // decorator is line 4
    }

    @Test
    void jsTwoSpaceIndentedVarIsNotASplitPoint() {
        StringBuilder sb = new StringBuilder();
        sb.append("function compute(input) {\n");
        sb.append("  var x = 1;\n");
        sb.append("  if (input > 0) {\n");
        sb.append("    console.log('positive value received here');\n");
        sb.append("  }\n");
        sb.append("  return input + x + 42 + 7 + 100 + 2000;\n");
        sb.append("}\n");
        // pad the body so the whole function is roughly 350 characters
        while (sb.length() < 340) {
            sb.insert(sb.length() - 2, "  // filler comment line to pad the body\n");
        }
        String content = sb.toString();
        assertThat(content.length()).isBetween(300, 400);

        List<Document> chunks = chunker.chunkFile("r", "util.js", content);

        assertThat(chunks).hasSize(1);
        assertThat(startLine(chunks.get(0))).isEqualTo(1);
        assertThat(endLine(chunks.get(0))).isEqualTo(linesOf(content).size());
    }

    @Test
    void jsIndentedVarDoesNotCreateBoundaryWhenFunctionFollowsTheSplit() {
        String fnF = "function fInner(input) {\n"
                + "  var x = 1;\n"
                + "  var y = 2;\n"
                + "  return input + x + y + '" + "f".repeat(200) + "';\n"
                + "}\n";
        String fnG = "function gSecond(input) {\n"
                + "  return '" + "g".repeat(260) + "';\n"
                + "}\n";
        String content = fnF + fnG;

        List<Document> chunks = chunker.chunkFile("r", "util.js", content);

        // Only the top-level declaration of gSecond may start a new chunk.
        assertThat(chunks).hasSize(2);
        assertThat(startLine(chunks.get(1))).isEqualTo(6);
        assertThat(body(chunks.get(1))).startsWith("function gSecond(input) {\n");
    }

    // ---------- oversized blocks ----------

    @Test
    void oversizedFunctionIsSplitWithinLimitAndStaysContiguous() {
        StringBuilder sb = new StringBuilder("def huge(data):\n");
        for (int i = 0; i < 60; i++) {
            sb.append("    value_").append(i).append(" = data[").append(i).append("] * 2 + 1\n");
        }
        String content = sb.toString();
        List<String> lines = linesOf(content);
        int longestLine = lines.stream().mapToInt(String::length).max().orElseThrow();

        List<Document> chunks = chunker.chunkFile("r", "huge.py", content);

        assertThat(chunks).hasSizeGreaterThan(1);
        assertContiguous(chunks, lines.size());
        for (Document d : chunks) {
            assertThat(body(d).length()).isLessThanOrEqualTo(400 + longestLine);
        }
    }

    // ---------- markdown ----------

    @Test
    void markdownSplitsOnHeadings() {
        String section = "Lorem ipsum dolor sit amet consectetur adipiscing elit sed do eiusmod tempor. ";
        String content = "# Title\n"
                + "## Section A\n" + section.repeat(3) + "\n"
                + "## Section B\n" + section.repeat(3) + "\n"
                + "## Section C\n" + section.repeat(3) + "\n";

        List<Document> chunks = chunker.chunkFile("r", "docs/guide.md", content);

        assertThat(chunks).hasSizeGreaterThanOrEqualTo(3);
        assertThat(chunks.get(0).getMetadata().get("language")).isEqualTo("md");
        assertThat(chunkContaining(chunks, "## Section A").getText()).doesNotContain("## Section B");
        assertThat(chunkContaining(chunks, "## Section B").getText()).doesNotContain("## Section C");
        assertThat(body(chunkContaining(chunks, "## Section B"))).startsWith("## Section B\n");
        assertThat(body(chunkContaining(chunks, "## Section C"))).startsWith("## Section C\n");
        assertContiguous(chunks, linesOf(content).size());
    }

    // ---------- empty input ----------

    @Test
    void blankOrNullContentReturnsEmptyList() {
        assertThat(chunker.chunkFile("r", "a.py", null)).isEmpty();
        assertThat(chunker.chunkFile("r", "a.py", "")).isEmpty();
        assertThat(chunker.chunkFile("r", "a.py", "   \n\t\n  ")).isEmpty();
    }
}
