package com.ujcms.common.lucene;

import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.SearcherManager;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 批量写入：一批只提交一次（重建全文索引不再逐篇同步写盘），提交后即可读到；批量更新按唯一标识替换，不产生重复文档
 */
class LuceneOperationsBatchTest {
    @Test
    void addAndUpdateInBatches() throws Exception {
        ByteBuffersDirectory directory = new ByteBuffersDirectory();
        StandardAnalyzer analyzer = new StandardAnalyzer();
        try (IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig(analyzer))) {
            SearcherManager searcherManager = new SearcherManager(writer, null);
            LuceneOperations operations = new LuceneOperations(writer, searcherManager, analyzer);

            operations.addDocuments(List.of(doc("1", "a"), doc("2", "b"), doc("3", "c")));
            try (DirectoryReader reader = DirectoryReader.open(directory)) {
                assertEquals(3, reader.numDocs());
                // 三篇只提交一次：这是空目录上的第一个提交
                long generation = reader.getIndexCommit().getGeneration();
                assertEquals(1, generation);

                Map<Term, Document> updates = new LinkedHashMap<>();
                updates.put(new Term("id", "1"), doc("1", "a2"));
                updates.put(new Term("id", "3"), doc("3", "c2"));
                operations.updateDocuments(updates);
                try (DirectoryReader after = DirectoryReader.open(directory)) {
                    assertEquals(3, after.numDocs());
                    // 两篇更新也只提交一次
                    assertEquals(generation + 1, after.getIndexCommit().getGeneration());
                    IndexSearcher searcher = new IndexSearcher(after);
                    assertEquals(1, searcher.count(new TermQuery(new Term("title", "a2"))));
                    assertEquals(0, searcher.count(new TermQuery(new Term("title", "a"))));
                    assertEquals(1, searcher.count(new TermQuery(new Term("title", "b"))));
                }
            }
            searcherManager.close();
        }
    }

    private static Document doc(String id, String title) {
        Document doc = new Document();
        doc.add(new StringField("id", id, Field.Store.NO));
        doc.add(new StoredField("id", id));
        doc.add(new StringField("title", title, Field.Store.NO));
        return doc;
    }
}
