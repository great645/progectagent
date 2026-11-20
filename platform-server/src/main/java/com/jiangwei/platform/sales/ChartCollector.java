package com.jiangwei.platform.sales;

import java.util.concurrent.atomic.AtomicReference;

/**
 * 一次问答内的图表收集器。
 *
 * <p>工具执行线程把 CHART_JSON 写入这里，SSE 编排线程在 token 结束后
 * 把它转成结构化 chart 事件，避免把 JSON 混进模型文本。</p>
 */
public class ChartCollector {

    private final AtomicReference<String> chartJson = new AtomicReference<>();

    public void set(String json) {
        chartJson.set(json);
    }

    public String get() {
        return chartJson.get();
    }
}
