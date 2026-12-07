package com.ujcms.common.lucene;

import static com.ujcms.common.lucene.HighlightDocument.FIELD_BODY;
import static com.ujcms.common.lucene.HighlightDocument.FIELD_TITLE;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.apache.commons.lang3.StringUtils;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.document.Document;
import org.apache.lucene.index.Fields;
import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.SearcherManager;
import org.apache.lucene.search.Sort;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.search.TopFieldCollector;
import org.apache.lucene.search.TopScoreDocCollector;
import org.apache.lucene.search.highlight.Highlighter;
import org.apache.lucene.search.highlight.QueryScorer;
import org.apache.lucene.search.highlight.SimpleFragmenter;
import org.apache.lucene.search.highlight.SimpleHTMLEncoder;
import org.apache.lucene.search.highlight.SimpleHTMLFormatter;
import org.apache.lucene.search.highlight.TokenSources;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.jspecify.annotations.Nullable;

import com.ujcms.common.query.OffsetLimitRequest;

/**
 * Lucene 操作模板
 *
 * @author PONY
 */
public class LuceneOperations {
    private final boolean autoCommit;
    private final IndexWriter indexWriter;
    private final SearcherManager searcherManager;
    private final Analyzer analyzer;

    public LuceneOperations(IndexWriter indexWriter, SearcherManager searcherManager, Analyzer analyzer,
                            boolean autoCommit) {
        this.indexWriter = indexWriter;
        this.searcherManager = searcherManager;
        this.analyzer = analyzer;
        this.autoCommit = autoCommit;
    }

    public LuceneOperations(IndexWriter indexWriter, SearcherManager searcherManager, Analyzer analyzer) {
        this(indexWriter, searcherManager, analyzer, true);
    }

    public <T> List<T> list(Query query, OffsetLimitRequest offsetLimit, @Nullable Sort sort, Function<Document, T> handle) {
        try {
            searcherManager.maybeRefresh();
            IndexSearcher searcher = searcherManager.acquire();
            try {
                // 只要排在前面的几条：不数总数
                TopDocs results = search(searcher, query, offsetLimit, sort, false);
                int length = results.scoreDocs.length;
                List<T> list = new ArrayList<>(length);
                for (ScoreDoc hit : results.scoreDocs) {
                    list.add(handle.apply(searcher.doc(hit.doc)));
                }
                return list;
            } finally {
                searcherManager.release(searcher);
            }
        } catch (Exception e) {
            throw new IllegalStateException("Error during lucene searching.", e);
        }
    }

    /**
     * 检索窗口的上限：一次检索最多取回排在前面的这么多条（偏移量加每页条数）。排在它之后的结果翻不到，按没有结果处理。
     * <p>
     * Lucene 取第 N 条之后的一页，要把前 N 条都收集、排序一遍，偏移量来自公开接口的地址参数：不设上限的话，
     * 一个很大的页码就让每次请求都收集整个索引；偏移量加每页条数超过 int 的范围时还会算出负数，检索直接出错。
     */
    public static final int MAX_RESULT_WINDOW = 10_000;

    /**
     * 不数总数时数到多少条为止：与 {@code searcher.search(query, n)} 的 {@code TOTAL_HITS_THRESHOLD} 相同。
     * 数够之后，按评分排序的检索可以跳过不可能排进前 n 条的命中，不必给每一条算分
     */
    private static final int TOTAL_HITS_THRESHOLD = 1000;

    /**
     * 取回排在前面的 n 条。
     * <p>
     * {@code countTotal} 为真时数出全部命中的条数：{@code searcher.search(query, n)} 数到 1000 条就不再往下数，
     * 总数只是下限，翻页条和“找到多少篇”会少算。数全要给每一条命中算分，命中多的检索慢得多，所以不用总数的检索
     * （只取排在前面几条）不数全。其余与 {@code searcher.search(query, n)} 相同：条数不超过索引的文档数，排序先改写
     */
    private static TopDocs search(IndexSearcher searcher, Query query, Pageable pageable, @Nullable Sort sort,
                                  boolean countTotal) throws IOException {
        int n = (int) Math.min(pageable.getOffset() + pageable.getPageSize(), MAX_RESULT_WINDOW);
        int numHits = Math.min(n, Math.max(1, searcher.getIndexReader().maxDoc()));
        int totalHitsThreshold = countTotal ? Integer.MAX_VALUE : TOTAL_HITS_THRESHOLD;
        if (sort != null) {
            return searcher.search(query, TopFieldCollector.createSharedManager(sort.rewrite(searcher), numHits,
                    null, totalHitsThreshold));
        }
        return searcher.search(query, TopScoreDocCollector.createSharedManager(numHits, null, totalHitsThreshold));
    }

    /**
     * 生成高亮片段的分页检索。
     *
     * @param countTotal 是否数出全部命中的条数。为假时页面的总数只是下限，翻页条和“找到多少篇”不能用它
     */
    public <T extends HighlightDocument> Page<T> page(Query query, Pageable pageable, @Nullable Sort sort, int fragmentSize,
                                                      boolean countTotal, Function<Document, T> handle) {
        // 高亮片段由模板原样输出：标题和正文里的文字先转义，只有 <em> 是标记
        Highlighter highlighter = new Highlighter(new SimpleHTMLFormatter("<em>", "</em>"), new SimpleHTMLEncoder(),
                new QueryScorer(query));
        highlighter.setTextFragmenter(new SimpleFragmenter(fragmentSize));
        return page(query, pageable, sort, highlighter, countTotal, handle);
    }

    /**
     * 不生成高亮片段的分页检索。只用命中文章的ID、标题等存储字段时用它：高亮要把每条命中的标题和正文重新分词
     *
     * @param countTotal 是否数出全部命中的条数。为假时页面的总数只是下限，翻页条和“找到多少篇”不能用它
     */
    public <T extends HighlightDocument> Page<T> page(Query query, Pageable pageable, @Nullable Sort sort,
                                                      boolean countTotal, Function<Document, T> handle) {
        return page(query, pageable, sort, (Highlighter) null, countTotal, handle);
    }

    private <T extends HighlightDocument> Page<T> page(Query query, Pageable pageable, @Nullable Sort sort,
                                                       @Nullable Highlighter highlighter, boolean countTotal,
                                                       Function<Document, T> handle) {
        if (pageable.getOffset() >= MAX_RESULT_WINDOW) {
            // 窗口之外：不检索
            return new PageImpl<>(Collections.emptyList(), pageable, 0);
        }
        try {
            searcherManager.maybeRefresh();
            IndexSearcher searcher = searcherManager.acquire();
            IndexReader indexReader = searcher.getIndexReader();
            try {
                TopDocs results = search(searcher, query, pageable, sort, countTotal);
                int length = results.scoreDocs.length;
                // 偏移量是 long：先比较再转 int，超出 int 范围的偏移量不会变成负的下标
                if (pageable.getOffset() >= length) {
                    return new PageImpl<>(Collections.emptyList(), pageable, 0);
                }
                int offset = (int) pageable.getOffset();
                List<T> content = new ArrayList<>(length - offset);
                for (int i = offset; i < length; i++) {
                    int docId = results.scoreDocs[i].doc;

                    // 查看评分细节
                    // Explanation explanation = searcher.explain(query, results.scoreDocs[i].doc)
                    // System.out.println(explanation)

                    T bean = handle.apply(searcher.doc(docId));
                    if (highlighter == null) {
                        content.add(bean);
                        continue;
                    }
                    // 处理高亮
                    Fields vectors = indexReader.getTermVectors(docId);
                    String title = bean.getTitle();
                    int maxStartOffset = highlighter.getMaxDocCharsToAnalyze() - 1;
                    TokenStream titleStream = TokenSources.getTokenStream(FIELD_TITLE, vectors, title,
                            analyzer, maxStartOffset);
                    bean.setHighlightTitle(highlighter.getBestFragment(titleStream, title));
                    // 这个方法更慢，弃用
                    // bean.setHighlightTitle(highlighter.getBestFragment(analyzer, FIELD_TITLE, title))
                    String body = bean.getBody();
                    if (StringUtils.isNotBlank(body)) {
                        TokenStream bodyStream = TokenSources.getTokenStream(FIELD_BODY, vectors, body,
                                analyzer, maxStartOffset);
                        bean.setHighlightBody(highlighter.getBestFragment(bodyStream, body));
                        // 这个方法更慢，弃用
                        // bean.setHighlightBody(highlighter.getBestFragment(analyzer, FIELD_BODY, body))
                    }
                    content.add(bean);
                }
                long total = results.totalHits.value;
                return new PageImpl<>(content, pageable, total);
            } finally {
                searcherManager.release(searcher);
            }
        } catch (Exception e) {
            throw new IllegalStateException("Error during lucene searching.", e);
        }
    }

    public void addDocument(Document document) {
        try {
            indexWriter.addDocument(document);
            if (autoCommit) {
                indexWriter.commit();
            }
        } catch (Exception e) {
            throw new IllegalStateException("Error during lucene adding a document.", e);
        }
    }

    /**
     * 批量添加，最后提交一次。逐篇提交时每次都要同步写盘（fsync），重建全文索引会慢一个数量级
     */
    public void addDocuments(Collection<Document> documents) {
        try {
            for (Document document : documents) {
                indexWriter.addDocument(document);
            }
            if (autoCommit) {
                indexWriter.commit();
            }
        } catch (Exception e) {
            throw new IllegalStateException("Error during lucene adding a document.", e);
        }
    }

    public void updateDocument(Term term, Document document) {
        try {
            indexWriter.updateDocument(term, document);
            if (autoCommit) {
                indexWriter.commit();
            }
        } catch (Exception e) {
            throw new IllegalStateException("Error during lucene updating a document.", e);
        }
    }

    /**
     * 批量更新，最后提交一次
     *
     * @param documents 文档的唯一标识（按它替换已有的文档）与文档
     */
    public void updateDocuments(Map<Term, Document> documents) {
        try {
            for (Map.Entry<Term, Document> entry : documents.entrySet()) {
                indexWriter.updateDocument(entry.getKey(), entry.getValue());
            }
            if (autoCommit) {
                indexWriter.commit();
            }
        } catch (Exception e) {
            throw new IllegalStateException("Error during lucene updating a document.", e);
        }
    }

    public void deleteDocuments(Term... terms) {
        try {
            indexWriter.deleteDocuments(terms);
            if (autoCommit) {
                indexWriter.commit();
            }
        } catch (Exception e) {
            throw new IllegalStateException(DELETE_ERROR, e);
        }
    }

    public void deleteDocuments(Term term) {
        try {
            indexWriter.deleteDocuments(term);
            if (autoCommit) {
                indexWriter.commit();
            }
        } catch (Exception e) {
            throw new IllegalStateException(DELETE_ERROR, e);
        }
    }

    public void deleteDocuments(Query... queries) {
        try {
            indexWriter.deleteDocuments(queries);
            if (autoCommit) {
                indexWriter.commit();
            }
        } catch (Exception e) {
            throw new IllegalStateException(DELETE_ERROR, e);
        }
    }

    public void deleteDocuments(Query query) {
        try {
            indexWriter.deleteDocuments(query);
            if (autoCommit) {
                indexWriter.commit();
            }
        } catch (Exception e) {
            throw new IllegalStateException(DELETE_ERROR, e);
        }
    }

    public void deleteAll() {
        try {
            indexWriter.deleteAll();
            if (autoCommit) {
                indexWriter.commit();
            }
        } catch (Exception e) {
            throw new IllegalStateException(DELETE_ERROR, e);
        }
    }

    private static final String DELETE_ERROR = "Error during lucene deleting a document.";
}
