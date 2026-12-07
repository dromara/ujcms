package com.ujcms.cms.core.lucene;

import com.ujcms.cms.core.lucene.domain.EsArticle;
import com.ujcms.common.lucene.LuceneOperations;
import com.ujcms.common.query.OffsetLimitRequest;
import com.ujcms.common.web.exception.Http400Exception;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.search.SearcherManager;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 公开检索接口的地址参数是要检索的文字，不是 Lucene 的查询语法。自定义字段 {@code s1}–{@code s6} 以前原样交给查询解析器：
 * 访客可以写通配符、模糊、正则、区间查询，可以指定别的字段，语法写错了是一个 500。
 */
class ArticleLuceneImplQueryInputTest {
    private final StandardAnalyzer analyzer = new StandardAnalyzer();
    private final ByteBuffersDirectory directory = new ByteBuffersDirectory();
    private IndexWriter writer;
    private SearcherManager manager;
    private ArticleLuceneImpl lucene;

    @BeforeEach
    void setUp() throws Exception {
        writer = new IndexWriter(directory, new IndexWriterConfig(analyzer));
        manager = new SearcherManager(writer, null);
        lucene = new ArticleLuceneImpl(new LuceneOperations(writer, manager, analyzer), analyzer);
        lucene.save(article(1L, "alpha report", "red apple"));
        lucene.save(article(2L, "beta report", "green pear"));
        lucene.save(article(3L, "gamma secret", "blue plum"));
    }

    @AfterEach
    void tearDown() throws Exception {
        manager.close();
        writer.close();
        directory.close();
    }

    private static EsArticle article(long id, String title, String s1) {
        EsArticle bean = new EsArticle();
        bean.setId(id);
        bean.setTitle(title);
        bean.setUrl("/article/" + id);
        bean.setStatus((short) 0);
        bean.setPublishDate(OffsetDateTime.now());
        bean.setS1(s1);
        bean.getSite().setId(1L);
        bean.getSite().setName("site");
        bean.getSite().setUrl("/");
        bean.getChannel().setId(10L);
        bean.getChannel().setName("channel");
        bean.getChannel().setUrl("/channel/10");
        return bean;
    }

    private List<Long> search(String s1) {
        ArticleLuceneArgs args = new ArticleLuceneArgs();
        args.setS1(s1);
        return lucene.findAll(args, null, new OffsetLimitRequest(0, 10)).getContent().stream()
                .map(EsArticle::getId).sorted().toList();
    }

    @Test
    void aPlainWordStillMatches() {
        assertEquals(List.of(1L), search("apple"));
        assertEquals(List.of(2L), search("green"));
    }

    @Test
    void queryOperatorsAreSearchedAsText() {
        // 通配符、指定别的字段、区间、取反：都不再是语法
        assertTrue(search("*").isEmpty());
        assertTrue(search("a*").isEmpty());
        assertTrue(search("title:secret").isEmpty());
        assertTrue(search("[a TO z]").isEmpty());
        assertTrue(search("/.*/").isEmpty());
        assertTrue(search("appl~2").isEmpty());
        // 写在词旁边的符号按分词规则去掉，词照常匹配
        assertEquals(List.of(1L), search("apple*"));
        assertEquals(List.of(1L), search("\"apple\""));
    }

    @Test
    void brokenSyntaxIsNotAServerError() {
        // 以前这些是解析错误：IllegalStateException，接口回答 500
        for (String input : new String[]{"(", "\"apple", "s1:", "apple^", "[a TO", "AND", "OR apple", "NOT"}) {
            search(input);
        }
        // AND、OR、NOT 是解析器的关键字，转义管不到：按普通的词检索
        assertEquals(List.of(1L), search("apple AND"));
        assertEquals(List.of(1L, 2L), search("apple OR pear"));
        assertEquals(List.of(1L, 2L), search("apple NOT pear"));
        assertEquals("apple and \\(pear or plum\\) not x ANDROID", ArticleLuceneImpl.literal("apple AND (pear OR plum) NOT x ANDROID"));
    }

    @Test
    void keywordsThatSplitIntoTooManyTermsAreABadRequest() {
        // 分出的词超过一条查询能带的子句数（1024）
        StringBuilder words = new StringBuilder();
        for (int i = 0; i < 1100; i++) {
            words.append('w').append(i).append(' ');
        }
        ArticleLuceneArgs args = new ArticleLuceneArgs();
        args.setTitle(words.toString());

        Http400Exception e = assertThrows(Http400Exception.class,
                () -> lucene.findAll(args, null, new OffsetLimitRequest(0, 10)));

        assertEquals("error.search.queryUnparsable", e.getMessage());
    }
}
