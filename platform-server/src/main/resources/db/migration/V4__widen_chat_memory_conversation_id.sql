-- Spring AI JDBC 记忆表默认 conversation_id 是 varchar(36)，
-- 旧接口的会话键是 u{userId}:{sessionId}，会超过 36；
-- 统一入口使用 conversation UUID，但仍需兼容旧接口。
ALTER TABLE public.spring_ai_chat_memory
    ALTER COLUMN conversation_id TYPE VARCHAR(128);
