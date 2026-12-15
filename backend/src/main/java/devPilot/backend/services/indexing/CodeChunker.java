package devPilot.backend.services.indexing;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.ai.document.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import devPilot.backend.services.ai.RagSettings;

/**
 * Splits a source file into chunks along declaration boundaries (functions, classes,
 * methods, markdown headings) instead of fixed token windows.
 *
 * <p>Every chunk:
 * <ul>
 *   <li>starts with a {@code // File: path (lines a-b)} header, so the path is part of the
 *       embedded and full-text-indexed text for every chunk, not just the first;</li>
 *   <li>carries 1-based {@code startLine}/{@code endLine} metadata used for citations.</li>
 * </ul>
 *
 * <p>Algorithm: find boundary lines (a declaration, pulled up over the comments/decorators
 * directly above it), cut the file into blocks at those lines, then greedily pack
 * consecutive blocks up to {@code maxChars}. A block larger than {@code maxChars} is
 * split at blank lines, then by line count as a last resort.
 */
@Component
public class CodeChunker {

    /** Function/type/member declarations; a boundary at indentation up to MAX_BOUNDARY_INDENT. */
    private static final Pattern MEMBER_DECLARATION = Pattern.compile(
            "^(?:export\\s+)?(?:default\\s+)?(?:async\\s+)?"
                    + "(?:def|class|function\\*?|func|fn|pub(?:\\(crate\\))?|impl|struct|interface|type|enum|trait"
                    + "|public|private|protected|internal|static|abstract|final|override|object)\\b");

    /** Variable-style declarations and assignments; a boundary only at column 0. */
    private static final Pattern TOP_LEVEL_DECLARATION = Pattern.compile(
            "^(?:export\\s+)?(?:const|let|var|module)\\b"
                    + "|^[\\w$.]+\\s*=\\s*(?:async\\s+)?function\\b"
                    + "|^[\\w$.]+\\s*=\\s*(?:async\\s+)?\\([^)]*\\)\\s*=>"
                    + "|^(?:module\\.)?exports(?:\\.[\\w$]+)?\\s*=");

    private static final Pattern MARKDOWN_HEADING = Pattern.compile("^#{1,3}\\s+\\S");

    private static final Pattern COMMENT_OR_DECORATOR = Pattern.compile(
            "^\\s*(?://|#(?!#)|/\\*|\\*|\\*/|@|\"\"\"|''')");

    private static final Set<String> MARKDOWN = Set.of("md", "mdx", "txt");

    /** Indentation (in columns, tab = 4) up to which a declaration still counts as a boundary. */
    private static final int MAX_BOUNDARY_INDENT = 4;

    private final CodeFileFilter fileFilter;
    private final int maxChars;
    private final int minChars;

    public CodeChunker(
            @Value("${app.indexing.max-chunk-chars:1500}") int maxChars,
            @Value("${app.indexing.min-chunk-chars:200}") int minChars,
            CodeFileFilter fileFilter) {
        this.maxChars = Math.max(200, maxChars);
        this.minChars = Math.max(0, Math.min(minChars, this.maxChars / 2));
        this.fileFilter = fileFilter;
    }

    public List<Document> chunkFile(String repoId, String filePath, String content) {
        if (content == null || content.isBlank()) {
            return List.of();
        }
        String language = fileFilter.detectLanguage(filePath);
        String[] lines = content.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        int lineCount = lines.length;
        if (lineCount > 0 && lines[lineCount - 1].isEmpty()) {
            lineCount--; // trailing newline is not a line of its own
        }

        List<int[]> ranges = chunkRanges(lines, lineCount, MARKDOWN.contains(language));
        List<Document> out = new ArrayList<>(ranges.size());
        for (int i = 0; i < ranges.size(); i++) {
            int start = ranges.get(i)[0];
            int end = ranges.get(i)[1]; // exclusive, 0-based
            String body = String.join("\n", java.util.Arrays.copyOfRange(lines, start, end));
            if (body.isBlank()) {
                continue;
            }
            String header = "// File: " + filePath + " (lines " + (start + 1) + "-" + end + ")\n";
            Map<String, Object> metadata = new HashMap<>();
            metadata.put(RagSettings.METADATA_REPO_ID, repoId);
            metadata.put("filePath", filePath);
            metadata.put("language", language);
            metadata.put("chunkIndex", out.size());
            metadata.put("startLine", start + 1);
            metadata.put("endLine", end);
            out.add(new Document(header + body, metadata));
        }
        return out;
    }

    /** Returns [start, endExclusive) line ranges (0-based) covering the file. Visible for tests. */
    List<int[]> chunkRanges(String[] lines, int lineCount, boolean markdown) {
        List<Integer> boundaries = boundaries(lines, lineCount, markdown);

        // Blocks between consecutive boundaries.
        List<int[]> blocks = new ArrayList<>();
        for (int b = 0; b < boundaries.size(); b++) {
            int start = boundaries.get(b);
            int end = b + 1 < boundaries.size() ? boundaries.get(b + 1) : lineCount;
            if (end > start) {
                blocks.addAll(splitOversized(lines, start, end));
            }
        }

        // Greedy packing of consecutive blocks.
        List<int[]> chunks = new ArrayList<>();
        int curStart = -1;
        int curEnd = -1;
        int curSize = 0;
        for (int[] block : blocks) {
            int size = size(lines, block[0], block[1]);
            if (curStart < 0) {
                curStart = block[0];
                curEnd = block[1];
                curSize = size;
            } else if (curSize + size <= maxChars || curSize < minChars) {
                curEnd = block[1];
                curSize += size;
            } else {
                chunks.add(new int[] {curStart, curEnd});
                curStart = block[0];
                curEnd = block[1];
                curSize = size;
            }
        }
        if (curStart >= 0) {
            chunks.add(new int[] {curStart, curEnd});
        }
        return chunks;
    }

    private List<Integer> boundaries(String[] lines, int lineCount, boolean markdown) {
        List<Integer> result = new ArrayList<>();
        result.add(0);
        for (int i = 1; i < lineCount; i++) {
            if (!isBoundary(lines[i], markdown)) {
                continue;
            }
            // Pull the boundary up over directly attached comments/decorators.
            int start = i;
            while (start - 1 > result.get(result.size() - 1)
                    && !lines[start - 1].isBlank()
                    && COMMENT_OR_DECORATOR.matcher(lines[start - 1]).find()) {
                start--;
            }
            if (start > result.get(result.size() - 1)) {
                result.add(start);
            }
        }
        return result;
    }

    private static boolean isBoundary(String line, boolean markdown) {
        if (line.isBlank()) {
            return false;
        }
        if (markdown) {
            return MARKDOWN_HEADING.matcher(line).find();
        }
        int indent = indent(line);
        if (indent > MAX_BOUNDARY_INDENT) {
            return false;
        }
        if (indent == 0 && TOP_LEVEL_DECLARATION.matcher(line).find()) {
            return true;
        }
        String stripped = line.substring(leadingWhitespace(line));
        return MEMBER_DECLARATION.matcher(stripped).find();
    }

    /** Splits [start, end) into pieces of at most maxChars, preferring blank lines. */
    private List<int[]> splitOversized(String[] lines, int start, int end) {
        List<int[]> pieces = new ArrayList<>();
        int pieceStart = start;
        int size = 0;
        int lastBlank = -1;
        for (int i = start; i < end; i++) {
            int lineSize = lines[i].length() + 1;
            if (size + lineSize > maxChars && i > pieceStart) {
                int cut = lastBlank > pieceStart ? lastBlank + 1 : i;
                pieces.add(new int[] {pieceStart, cut});
                pieceStart = cut;
                size = size(lines, pieceStart, i);
                lastBlank = -1;
            }
            size += lineSize;
            if (lines[i].isBlank()) {
                lastBlank = i;
            }
        }
        if (end > pieceStart) {
            pieces.add(new int[] {pieceStart, end});
        }
        return pieces;
    }

    private static int size(String[] lines, int start, int end) {
        int n = 0;
        for (int i = start; i < end; i++) {
            n += lines[i].length() + 1;
        }
        return n;
    }

    private static int leadingWhitespace(String line) {
        int i = 0;
        while (i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) {
            i++;
        }
        return i;
    }

    private static int indent(String line) {
        int cols = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == ' ') {
                cols++;
            } else if (c == '\t') {
                cols += 4;
            } else {
                break;
            }
        }
        return cols;
    }
}
