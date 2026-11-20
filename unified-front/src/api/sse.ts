/**
 * 统一 SSE 解析器：知识库对话、销售对话共用。
 * 只负责解析 event/data 帧，不关心业务事件名。
 */
export interface SseFrame {
  event: string;
  data: string;
}

export async function consumeSse(
  response: Response,
  onFrame: (frame: SseFrame) => void,
): Promise<void> {
  if (!response.body) {
    throw new Error('No response body');
  }
  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let buffer = '';
  let event = '';
  let dataLines: string[] = [];

  const dispatch = () => {
    if (dataLines.length === 0) {
      event = '';
      return;
    }
    const data = dataLines.join('\n');
    onFrame({ event: event || 'message', data });
    event = '';
    dataLines = [];
  };

  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    buffer += decoder.decode(value, { stream: true });
    const lines = buffer.split('\n');
    buffer = lines.pop() ?? '';
    for (const raw of lines) {
      const line = raw.replace(/\r$/, '');
      if (line === '') {
        dispatch();
      } else if (line.startsWith('event:')) {
        event = line.slice(6).trim();
      } else if (line.startsWith('data:')) {
        // 后端 SseEmitter 直接写 data:<value>，不再额外去掉空格，避免吃掉 token 的前导空格
        dataLines.push(line.slice(5));
      }
    }
  }
  if (dataLines.length > 0 || event) {
    dispatch();
  }
}
