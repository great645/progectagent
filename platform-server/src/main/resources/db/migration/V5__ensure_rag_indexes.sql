-- 已有 platform 库在 V1 baseline 之前已存在，V1 被 Flyway 跳过，
-- 因此 content_tsv 列/索引/触发器需要单独补一次（幂等）。
ALTER TABLE public.kb_doc_chunk
    ADD COLUMN IF NOT EXISTS content_tsv tsvector;

CREATE INDEX IF NOT EXISTS idx_chunk_content_tsv
    ON public.kb_doc_chunk USING GIN (content_tsv);

CREATE INDEX IF NOT EXISTS idx_chunk_embedding
    ON public.kb_doc_chunk
    USING hnsw (embedding vector_cosine_ops) WITH (m = 16, ef_construction = 128);

CREATE OR REPLACE FUNCTION public.update_chunk_tsv()
RETURNS TRIGGER AS $$
BEGIN
    NEW.content_tsv := to_tsvector('simple', NEW.content);
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trigger_chunk_tsv ON public.kb_doc_chunk;
CREATE TRIGGER trigger_chunk_tsv
    BEFORE INSERT OR UPDATE OF content ON public.kb_doc_chunk
    FOR EACH ROW EXECUTE FUNCTION public.update_chunk_tsv();
