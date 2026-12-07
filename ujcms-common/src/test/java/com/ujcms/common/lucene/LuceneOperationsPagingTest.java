package com.ujcms.common.lucene;

import com.ujcms.common.query.OffsetLimitRequest;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.SearcherManager;
import org.apache.lucene.search.Sort;
import org.apache.lucene.search.SortField;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 全文检索的翻页：偏移量来自公开接口的地址参数。很大的页码不能让检索出错（偏移量加每页条数超过 int 的范围时
 * 以前算出负数，是一个 500），也不能让每次请求都收集整个索引——超出检索窗口的页按没有结果处理。
 */
class LuceneOperationsPagingTest {
    private static final int DOCS = 25;

    private final StandardAnalyzer analyzer = new StandardAnalyzer();
    private final ByteBuffersDirectory directory = new ByteBuffersDirectory();
    private IndexWriter writer;
    private SearcherManager manager;
    private LuceneOperations operations;

    static class Doc implements HighlightDocument {
        final String title;

        Doc(String title) {
            this.title = title;
        }

        @Override
        public String getTitle() {
            return title;
        }

        @Override
        @Nullable
        public String getBody() {
            return null;
        }

        @Override
        public void setHighlightTitle(@Nullable String highlightTitle) {
            // 不用高亮
        }

        @Override
        public void setHighlightBody(@Nullable String highlightBody) {
            // 不用高亮
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        writer = new IndexWriter(directory, new IndexWriterConfig(analyzer));
        for (int i = 0; i < DOCS; i++) {
            Document doc = new Document();
            doc.add(new StringField(HighlightDocument.FIELD_TITLE, "doc-" + i, Field.Store.YES));
            writer.addDocument(doc);
        }
        writer.commit();
        manager = new SearcherManager(writer, null);
        operations = new LuceneOperations(writer, manager, analyzer);
    }

    @AfterEach
    void tearDown() throws Exception {
        manager.close();
        writer.close();
        directory.close();
    }

    private Page<Doc> page(Pageable pageable) {
        return page(pageable, true);
    }

    private Page<Doc> page(Pageable pageable, boolean countTotal) {
        return operations.page(new MatchAllDocsQuery(), pageable, null, countTotal,
                d -> new Doc(d.get(HighlightDocument.FIELD_TITLE)));
    }

    private void addMore(int extra) throws Exception {
        for (int i = 0; i < extra; i++) {
            Document doc = new Document();
            doc.add(new StringField(HighlightDocument.FIELD_TITLE, "more-" + i, Field.Store.YES));
            writer.addDocument(doc);
        }
        writer.commit();
        manager.maybeRefreshBlocking();
    }

    private static List<String> titles(Page<Doc> page) {
        return page.getContent().stream().map(d -> d.title).toList();
    }

    @Test
    void anOrdinaryPageIsUnchanged() {
        Page<Doc> second = page(PageRequest.of(1, 10));

        assertEquals(10, second.getContent().size());
        assertEquals("doc-10", second.getContent().get(0).title);
        assertEquals(DOCS, second.getTotalElements());
        assertEquals(5, page(PageRequest.of(2, 10)).getContent().size());
        assertEquals(5, page(OffsetLimitRequest.of(20, 1000)).getContent().size());
    }

    @Test
    void aPagePastTheLastResultIsEmpty() {
        assertTrue(page(PageRequest.of(3, 10)).getContent().isEmpty());
        assertTrue(page(OffsetLimitRequest.of(DOCS, 10)).getContent().isEmpty());
    }

    @Test
    void anOffsetBeyondIntRangeIsAnEmptyPageNotAnError() {
        // 偏移量 = 页码 × 每页条数，是 long：2147483 × 1000 加上每页条数就超过了 int 的范围
        assertTrue(page(PageRequest.of(Integer.MAX_VALUE / 1000, 1000)).getContent().isEmpty());
        assertTrue(page(PageRequest.of(Integer.MAX_VALUE, 1000)).getContent().isEmpty());
        assertTrue(page(OffsetLimitRequest.of(Integer.MAX_VALUE, 1000)).getContent().isEmpty());
    }

    @Test
    void theResultWindowIsCapped() {
        // 窗口之内的最后一页照常；窗口之外的不检索，按没有结果处理
        int window = LuceneOperations.MAX_RESULT_WINDOW;
        assertTrue(page(OffsetLimitRequest.of(window, 10)).getContent().isEmpty());
        assertEquals(DOCS, page(OffsetLimitRequest.of(0, window)).getContent().size());
        // 偏移量在窗口之内、加上每页条数超出窗口：只取到窗口为止
        assertEquals(5, page(OffsetLimitRequest.of(20, window)).getContent().size());
    }

    @Test
    void theTotalIsExactBeyondAThousandHits() throws Exception {
        // search(query, n) 数到 1000 条就停：总数是下限，翻页条会少算页数。按评分排和按字段排都要数全
        int extra = 1500;
        addMore(extra);
        int total = DOCS + extra;

        assertEquals(total, page(PageRequest.of(0, 10)).getTotalElements());
        Page<Doc> sorted = operations.page(new MatchAllDocsQuery(), PageRequest.of(0, 10),
                new Sort(SortField.FIELD_DOC), true, d -> new Doc(d.get(HighlightDocument.FIELD_TITLE)));
        assertEquals(total, sorted.getTotalElements());
        assertEquals(10, sorted.getContent().size());
    }

    @Test
    void aSearchThatDoesNotCountReturnsTheSameHits() throws Exception {
        // 不数总数只是少数几条之后不再给命中计数：取回的仍是同样的几条、同样的顺序，总数是下限
        int extra = 1500;
        addMore(extra);
        int total = DOCS + extra;

        Page<Doc> counted = page(PageRequest.of(1, 10), true);
        Page<Doc> uncounted = page(PageRequest.of(1, 10), false);
        assertEquals(titles(counted), titles(uncounted));
        assertEquals("doc-10", uncounted.getContent().get(0).title);
        assertTrue(uncounted.getTotalElements() <= total);
        assertEquals(List.of("doc-0", "doc-1", "doc-2"), operations.list(new MatchAllDocsQuery(),
                OffsetLimitRequest.of(0, 3), null, d -> d.get(HighlightDocument.FIELD_TITLE)));
    }
}
