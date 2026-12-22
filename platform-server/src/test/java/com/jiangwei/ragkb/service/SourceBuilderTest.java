package com.jiangwei.ragkb.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiangwei.ragkb.dto.RagResponse;
import com.jiangwei.ragkb.entity.DocChunk;
import com.jiangwei.ragkb.entity.KbDocument;
import com.jiangwei.ragkb.repository.KbDocumentRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SourceBuilderTest {

    @Mock private CitationParser citationParser;
    @Mock private KbDocumentRepository documentRepository;

    private DocChunk chunk(long id, long docId, long kbId) {
        DocChunk c = new DocChunk();
        c.setId(id);
        c.setDocId(docId);
        c.setDocVersion(2);
        c.setKbId(kbId);
        c.setContent("内容" + id);
        return c;
    }

    private KbDocument doc(long id, long kbId, boolean deleted, String name) {
        KbDocument d = new KbDocument();
        d.setId(id);
        d.setKbId(kbId);
        d.setIsDeleted(deleted);
        d.setFileName(name);
        return d;
    }

    @Test
    @DisplayName("引用来源只返回存在、未删除且属于同一 KB 的文档；无效编号跳过")
    void returnsOnlyValidExistingSources() {
        SourceBuilder builder = new SourceBuilder(citationParser, documentRepository, new ObjectMapper());
        List<HybridRetrieverService.ScoredChunk> chunks = List.of(
                new HybridRetrieverService.ScoredChunk(chunk(1, 10, 1), 0.9),
                new HybridRetrieverService.ScoredChunk(chunk(2, 20, 1), 0.8),
                new HybridRetrieverService.ScoredChunk(chunk(3, 30, 1), 0.7));
        when(citationParser.extractCitedIndices("答案[参考1][参考2][参考3][参考9]"))
                .thenReturn(Set.of(1, 2, 3, 9));
        when(documentRepository.findAllById(any())).thenReturn(List.of(
                doc(10, 1, false, "有效.pdf"),
                doc(20, 1, true, "已删除.pdf"),
                doc(30, 999, false, "跨库.pdf")));

        List<RagResponse.Source> sources = builder.buildSources(
                "答案[参考1][参考2][参考3][参考9]", chunks);

        assertEquals(1, sources.size());
        assertEquals("有效.pdf", sources.get(0).getDocName());
        assertEquals(1L, sources.get(0).getKbId());
        assertEquals(2, sources.get(0).getDocumentVersion());
        assertEquals(1L, sources.get(0).getChunkId());
    }
}
