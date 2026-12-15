package devPilot.backend.services.ai;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * RAG retrieval step. Hybrid by default: the repository's nearest chunks by embedding and
 * its best full-text matches (exact identifiers, file names) are fused with reciprocal
 * rank fusion, and the top {@link RagSettings#TOP_K_CHUNKS} go to the prompt.
 */
@Service
public class CodeContextRetriever {
    private static final String NO_MATCHES = "(no matching code chunks found)";

    private final EmbeddingModel embeddingModel;
    private final ChunkSearchRepository chunkSearch;
    private final CitationMapper citationMapper;
    private final RetrievalCache cache;
    private final String embeddingNamespace;
    private final boolean hybrid;
    private final int candidates;
    /** Encodes the retrieval settings into the result cache key, e.g. "h1-c40-k8". */
    private final String resultNamespace;

    public CodeContextRetriever(
            EmbeddingModel embeddingModel,
            ChunkSearchRepository chunkSearch,
            CitationMapper citationMapper,
            RetrievalCache cache,
            @Value("${spring.ai.model.embedding:openai}-${spring.ai.ollama.embedding.model:}${spring.ai.openai.embedding.options.model:}")
            String embeddingNamespace,
            @Value("${app.retrieval.hybrid:true}") boolean hybrid,
            @Value("${app.retrieval.candidates:40}") int candidates) {
        this.embeddingModel = embeddingModel;
        this.chunkSearch = chunkSearch;
        this.citationMapper = citationMapper;
        this.cache = cache;
        this.embeddingNamespace = embeddingNamespace;
        this.hybrid = hybrid;
        this.candidates = Math.max(RagSettings.TOP_K_CHUNKS, candidates);
        this.resultNamespace = "h" + (hybrid ? 1 : 0) + "-c" + this.candidates + "-k" + RagSettings.TOP_K_CHUNKS;
    }

    public RetrievedContext retrieve(UUID repositoryId, String question) {
        String repoId = repositoryId.toString();
        List<Document> cached = cache.getResults(repoId, resultNamespace, question);
        if (cached != null) {
            return toContext(cached);
        }
        List<Document> documents = search(repoId, question, embed(question));
        cache.putResults(repoId, resultNamespace, question, documents);
        return toContext(documents);
    }

    private List<Document> search(String repoId, String question, float[] queryEmbedding) {
        if (!hybrid) {
            return chunkSearch.vectorSearch(repoId, queryEmbedding, RagSettings.TOP_K_CHUNKS);
        }
        List<Document> semantic = chunkSearch.vectorSearch(repoId, queryEmbedding, candidates);
        List<Document> keyword = chunkSearch.keywordSearch(repoId, KeywordQuery.fromQuestion(question), candidates);
        return RankFusion.fuse(
                List.of(semantic, keyword), Document::getId, RankFusion.DEFAULT_K, RagSettings.TOP_K_CHUNKS);
    }

    /** Query embedding, cached per embedding model so repeated questions skip the model call. */
    private float[] embed(String question) {
        float[] cachedEmbedding = cache.getEmbedding(embeddingNamespace, question);
        if (cachedEmbedding != null) {
            return cachedEmbedding;
        }
        float[] embedding = embeddingModel.embed(question);
        cache.putEmbedding(embeddingNamespace, question, embedding);
        return embedding;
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
