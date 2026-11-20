package com.jiangwei.ragkb.service.loader;

import com.vladsch.flexmark.html.HtmlRenderer;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.util.ast.Document;
import com.vladsch.flexmark.util.ast.Node;
import com.vladsch.flexmark.util.sequence.BasedSequence;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
@Slf4j
public class MarkdownParser implements DocumentParser {

    private static final Pattern HEADING_PATTERN = Pattern.compile("^#{1,3}\\s+(.+)");
    private static final Pattern CODE_BLOCK_PATTERN = Pattern.compile("```[\\s\\S]*?```");

    @Override
    public String supportedType() {
        return "MD";
    }

    @Override
    public ParseResult parse(InputStream inputStream, String fileName) {
        try {
            String markdown = new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
            List<ParseResult.PageContent> pages = new ArrayList<>();

            // 按一级/二级标题切分为多个节
            String[] lines = markdown.split("\n");
            StringBuilder currentSection = new StringBuilder();
            String currentTitle = null;
            int sectionCount = 0;

            for (String line : lines) {
                Matcher m = HEADING_PATTERN.matcher(line);
                if (m.matches() && (line.startsWith("# ") || line.startsWith("## "))) {
                    if (currentSection.length() > 100) {
                        pages.add(ParseResult.PageContent.builder()
                                .pageNum(++sectionCount)
                                .text(stripMarkdownSyntax(currentSection.toString()))
                                .sectionTitle(currentTitle)
                                .build());
                        currentSection = new StringBuilder();
                    }
                    currentTitle = m.group(1);
                }
                currentSection.append(line).append("\n");
            }

            if (!currentSection.isEmpty()) {
                pages.add(ParseResult.PageContent.builder()
                        .pageNum(++sectionCount)
                        .text(stripMarkdownSyntax(currentSection.toString()))
                        .sectionTitle(currentTitle)
                        .build());
            }

            // 如果切分后没有内容（文档没有标题），整体作为一页
            if (pages.isEmpty()) {
                pages.add(ParseResult.PageContent.builder()
                        .pageNum(1)
                        .text(stripMarkdownSyntax(markdown))
                        .build());
            }

            log.info("[MD解析] 文件={}，分节={}节", fileName, pages.size());

            return ParseResult.builder()
                    .success(true)
                    .pages(pages)
                    .totalPages(pages.size())
                    .build();

        } catch (Exception e) {
            log.error("[MD解析] 文件={}，解析失败：{}", fileName, e.getMessage(), e);
            return ParseResult.failure("Markdown 解析失败：" + e.getMessage());
        }
    }

    /**
     * 去除 Markdown 语法符号，提取纯文本
     */
    private String stripMarkdownSyntax(String markdown) {
        return markdown
                .replaceAll("```[\\s\\S]*?```", " [代码块] ")  // 代码块替换为标记
                .replaceAll("`([^`]+)`", "$1")                  // 行内代码去掉反引号
                .replaceAll("!\\[.*?\\]\\(.*?\\)", " [图片] ")  // 图片
                .replaceAll("\\[([^\\]]+)\\]\\(.*?\\)", "$1")   // 链接保留文字
                .replaceAll("#{1,6}\\s+", "")                   // 标题符号
                .replaceAll("\\*\\*([^*]+)\\*\\*", "$1")        // 加粗
                .replaceAll("\\*([^*]+)\\*", "$1")              // 斜体
                .replaceAll("^[-*+]\\s+", "")                   // 无序列表
                .replaceAll("^\\d+\\.\\s+", "")                 // 有序列表
                .replaceAll("\\n{3,}", "\n\n")
                .strip();
    }
}