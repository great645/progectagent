-- V11 AI 每日生成的预警说明（固定规则模板 + Agent 判断融合）
ALTER TABLE public.terminal_warning_record
    ADD COLUMN IF NOT EXISTS ai_description TEXT,
    ADD COLUMN IF NOT EXISTS ai_generated_at TIMESTAMP;
