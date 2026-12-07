package com.ujcms.common.lucene;

import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.FieldType;
import org.apache.lucene.index.IndexOptions;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.SearcherManager;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 搜索结果的高亮片段由模板原样输出：标题、正文里的文字必须先转义，只有包住关键词的 {@code <em>} 是标记。
 * 正文取自去掉标签后的纯文本，原文里写成 {@code &lt;img …&gt;} 的文字到这里已是真正的尖括号。
 */
class LuceneHighlightEscapeTest {
    static class Doc implements HighlightDocument {
        final String title;
        final String body;
        String highlightTitle;
        String highlightBody;

        Doc(String title, String body) {
            this.title = title;
            this.body = body;
        }

        @Override
        public String getTitle() {
            return title;
        }

        @Override
        public String getBody() {
            return body;
        }

        @Override
        public void setHighlightTitle(@Nullable String highlightTitle) {
            this.highlightTitle = highlightTitle;
        }

        @Override
        public void setHighlightBody(@Nullable String highlightBody) {
            this.highlightBody = highlightBody;
        }
    }

    @Test
    void highlightedTextIsEscaped() throws Exception {
        StandardAnalyzer analyzer = new StandardAnalyzer();
        try (ByteBuffersDirectory dir = new ByteBuffersDirectory();
             IndexWriter writer = new IndexWriter(dir, new IndexWriterConfig(analyzer))) {
            FieldType type = new FieldType();
            type.setIndexOptions(IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS);
            type.setStored(true);
            type.setTokenized(true);
            type.setStoreTermVectors(true);
            type.setStoreTermVectorPositions(true);
            type.setStoreTermVectorOffsets(true);
            Document doc = new Document();
            doc.add(new Field(HighlightDocument.FIELD_TITLE, "keyword <img src=x onerror=alert(1)>", type));
            doc.add(new Field(HighlightDocument.FIELD_BODY, "before <script>alert(2)</script> keyword after", type));
            writer.addDocument(doc);
            writer.commit();
            SearcherManager manager = new SearcherManager(writer, null);
            LuceneOperations operations = new LuceneOperations(writer, manager, analyzer);

            Page<Doc> page = operations.page(new TermQuery(new Term(HighlightDocument.FIELD_BODY, "keyword")),
                    PageRequest.of(0, 10), null, 200, true,
                    d -> new Doc(d.get(HighlightDocument.FIELD_TITLE), d.get(HighlightDocument.FIELD_BODY)));

            assertEquals(1, page.getContent().size());
            String body = page.getContent().get(0).highlightBody;
            assertTrue(body.contains("<em>keyword</em>"), body);
            assertFalse(body.contains("<script>"), body);
            assertTrue(body.contains("&lt;script&gt;"), body);
            manager.close();
        }
    }
}
