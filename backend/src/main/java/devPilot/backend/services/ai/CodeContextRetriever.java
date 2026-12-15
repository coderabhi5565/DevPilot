package devPilot.backend.services.ai;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

/**
 * RAG retrieval step: embed the question, then find the repository's closest code chunks.
 */
@Service
@RequiredArgsConstructor
public class CodeContextRetriever {
    private static final String NO_MATCHES = "(no matching code chunks found)";

    private final EmbeddingModel embeddingModel;
    private final ChunkSearchRepository chunkSearch;
    private final CitationMapper citationMapper;

    public RetrievedContext retrieve(UUID repositoryId, String question) {
        float[] queryEmbedding = embeddingModel.embed(question);
        List<Document> documents = chunkSearch.vectorSearch(
                repositoryId.toString(), queryEmbedding, RagSettings.TOP_K_CHUNKS);
        return toContext(documents);
    }

    private RetrievedContext toContext(List<Document> documents) {
        var citations = documents.stream()
                .map(citationMapper::fromDocument)
                .distinct()
                .toList();

        var contextText = documents.stream()
                .map(Document::getText)
                .collect(Collectors.joining("\n\n---\n\n"));

        if (contextText.isBlank()) {
            contextText = NO_MATCHES;
        }
        return new RetrievedContext(citations, contextText);
    }
}
