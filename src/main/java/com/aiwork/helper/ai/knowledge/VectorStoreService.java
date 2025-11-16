package com.aiwork.helper.ai.knowledge;

import com.aiwork.helper.config.DashScopeProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 向量存储服务
 * 对应Go版本: getKnowledgeStore使用的Redis Vector Store
 *
 * 功能:
 * - 文本向量化(使用DashScope Embedding API)
 * - 向量存储(内存存储,可扩展为Redis/Milvus)
 * - 相似度检索
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VectorStoreService {

    private final DashScopeProperties dashScopeProperties;
    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate = new RestTemplate();

    /**
     * 内存中的向量存储
     * key: 文档ID, value: 文档块+向量
     */
    private final Map<String, StoredDocument> vectorStore = new HashMap<>();
    private int documentIdCounter = 0;

    /**
     * 添加文档到向量库
     * 对应Go版本: store.AddDocuments
     *
     * @param chunks 文档块列表
     */
    public void addDocuments(List<PDFProcessor.DocumentChunk> chunks) throws Exception {
        log.info("开始添加 {} 个文档块到向量库", chunks.size());

        for (PDFProcessor.DocumentChunk chunk : chunks) {
            // 1. 生成文档向量
            float[] embedding = generateEmbedding(chunk.getContent());

            // 2. 存储文档
            String docId = "doc_" + (documentIdCounter++);
            StoredDocument storedDoc = new StoredDocument();
            storedDoc.setId(docId);
            storedDoc.setContent(chunk.getContent());
            storedDoc.setSource(chunk.getSource());
            storedDoc.setChunkIndex(chunk.getChunkIndex());
            storedDoc.setEmbedding(embedding);

            vectorStore.put(docId, storedDoc);
        }

        log.info("文档添加完成，当前向量库大小: {}", vectorStore.size());
    }

    /**
     * 搜索相似文档
     * 对应Go版本: vectorstores.ToRetriever(k.store, 1)
     *
     * @param query 查询文本
     * @param topK 返回前K个最相似的文档
     * @return 相似文档列表
     */
    public List<StoredDocument> searchSimilar(String query, int topK) throws Exception {
        if (vectorStore.isEmpty()) {
            log.warn("向量库为空，无法检索");
            return new ArrayList<>();
        }

        // 1. 生成查询向量
        float[] queryEmbedding = generateEmbedding(query);

        // 2. 计算所有文档的相似度
        List<SimilarityScore> scores = new ArrayList<>();
        for (StoredDocument doc : vectorStore.values()) {
            float similarity = cosineSimilarity(queryEmbedding, doc.getEmbedding());
            scores.add(new SimilarityScore(doc, similarity));
        }

        // 3. 排序并返回topK
        scores.sort((a, b) -> Float.compare(b.similarity, a.similarity));

        List<StoredDocument> results = new ArrayList<>();
        for (int i = 0; i < Math.min(topK, scores.size()); i++) {
            results.add(scores.get(i).document);
            log.debug("检索结果 {}: 相似度={}, 内容={}",
                    i+1, scores.get(i).similarity,
                    scores.get(i).document.getContent().substring(0, Math.min(100, scores.get(i).document.getContent().length())));
        }

        return results;
    }

    /**
     * 使用DashScope Embedding API生成文本向量
     *
     * @param text 文本
     * @return 向量
     */
    private float[] generateEmbedding(String text) throws Exception {
        // 构建请求
        ObjectNode requestBody = objectMapper.createObjectNode();
        requestBody.put("model", dashScopeProperties.getEmbedding().getModel());

        ObjectNode input = objectMapper.createObjectNode();
        input.putArray("texts").add(text);
        requestBody.set("input", input);

        // 设置请求头
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Authorization", "Bearer " + dashScopeProperties.getApiKey());

        HttpEntity<String> request = new HttpEntity<>(
                objectMapper.writeValueAsString(requestBody), headers);

        // 调用Embedding API
        String url = dashScopeProperties.getBaseUrl().replace("/v1", "") + "/services/embeddings/text-embedding/text-embedding";
        ResponseEntity<String> response = restTemplate.postForEntity(url, request, String.class);

        // 解析响应
        JsonNode responseJson = objectMapper.readTree(response.getBody());
        JsonNode embeddingNode = responseJson
                .path("output")
                .path("embeddings")
                .path(0)
                .path("embedding");

        if (embeddingNode.isArray()) {
            ArrayNode arrayNode = (ArrayNode) embeddingNode;
            float[] embedding = new float[arrayNode.size()];
            for (int i = 0; i < arrayNode.size(); i++) {
                embedding[i] = (float) arrayNode.get(i).asDouble();
            }
            return embedding;
        }

        throw new Exception("无法生成文本向量");
    }

    /**
     * 计算余弦相似度
     *
     * @param vec1 向量1
     * @param vec2 向量2
     * @return 相似度 (0-1)
     */
    private float cosineSimilarity(float[] vec1, float[] vec2) {
        if (vec1.length != vec2.length) {
            throw new IllegalArgumentException("向量维度不匹配");
        }

        float dotProduct = 0.0f;
        float norm1 = 0.0f;
        float norm2 = 0.0f;

        for (int i = 0; i < vec1.length; i++) {
            dotProduct += vec1[i] * vec2[i];
            norm1 += vec1[i] * vec1[i];
            norm2 += vec2[i] * vec2[i];
        }

        if (norm1 == 0.0f || norm2 == 0.0f) {
            return 0.0f;
        }

        return dotProduct / (float) (Math.sqrt(norm1) * Math.sqrt(norm2));
    }

    /**
     * 清空向量库
     */
    public void clear() {
        vectorStore.clear();
        documentIdCounter = 0;
        log.info("向量库已清空");
    }

    /**
     * 获取向量库大小
     */
    public int size() {
        return vectorStore.size();
    }

    /**
     * 存储的文档
     */
    public static class StoredDocument {
        private String id;
        private String content;
        private String source;
        private int chunkIndex;
        private float[] embedding;

        public String getId() {
            return id;
        }

        public void setId(String id) {
            this.id = id;
        }

        public String getContent() {
            return content;
        }

        public void setContent(String content) {
            this.content = content;
        }

        public String getSource() {
            return source;
        }

        public void setSource(String source) {
            this.source = source;
        }

        public int getChunkIndex() {
            return chunkIndex;
        }

        public void setChunkIndex(int chunkIndex) {
            this.chunkIndex = chunkIndex;
        }

        public float[] getEmbedding() {
            return embedding;
        }

        public void setEmbedding(float[] embedding) {
            this.embedding = embedding;
        }
    }

    /**
     * 相似度分数
     */
    private static class SimilarityScore {
        StoredDocument document;
        float similarity;

        SimilarityScore(StoredDocument document, float similarity) {
            this.document = document;
            this.similarity = similarity;
        }
    }
}
