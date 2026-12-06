package com.jiangwei.platform.chat;

import com.jiangwei.ragkb.exception.BizException;
import com.jiangwei.ragkb.service.DocumentLoaderService;
import com.jiangwei.ragkb.service.loader.ParseResult;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Service;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 对话附件：PDF/Word/Excel/CSV/TXT/MD 提取文本，图片走视觉模型识别。
 * 提取结果作为当前问题的上下文，不落库、不进入知识库。
 */
@Service
@Slf4j
public class ChatAttachmentService {

    private final DocumentLoaderService documentLoaderService;
    private final ChatClient chatClient;

    public ChatAttachmentService(DocumentLoaderService documentLoaderService, ChatModel chatModel) {
        this.documentLoaderService = documentLoaderService;
        this.chatClient = ChatClient.builder(chatModel).build();
    }

    public Map<String, Object> extract(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw BizException.badRequest("附件不能为空");
        }
        if (file.getSize() > 20 * 1024 * 1024) {
            throw BizException.badRequest("附件不能超过 20MB");
        }
        String name = file.getOriginalFilename() == null ? "attachment" : file.getOriginalFilename();
        String ext = extension(name);
        try {
            String text;
            String type;
            if (isImage(ext)) {
                type = "image";
                text = describeImage(file, ext);
            } else if (isExcel(ext)) {
                type = "excel";
                text = readExcel(file);
            } else if ("csv".equals(ext)) {
                type = "csv";
                text = new String(file.getBytes(), StandardCharsets.UTF_8);
            } else {
                type = ext;
                ParseResult result = documentLoaderService.load(
                        new ByteArrayInputStream(file.getBytes()), name);
                if (!result.isSuccess()) {
                    throw BizException.badRequest(result.getErrorMsg());
                }
                text = result.getFullText();
            }
            if (text == null || text.isBlank()) {
                throw BizException.badRequest("附件没有提取到可读内容");
            }
            if (text.length() > 20000) text = text.substring(0, 20000) + "\n...[内容已截断]";
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("name", name);
            result.put("type", type);
            result.put("text", text);
            return result;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("附件解析失败: {}", name, e);
            throw BizException.badRequest("附件解析失败：" + e.getMessage());
        }
    }

    private String readExcel(MultipartFile file) throws Exception {
        try (InputStream in = file.getInputStream(); Workbook workbook = WorkbookFactory.create(in)) {
            StringBuilder sb = new StringBuilder();
            DataFormatter formatter = new DataFormatter(Locale.CHINA);
            for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
                Sheet sheet = workbook.getSheetAt(s);
                sb.append("【工作表】").append(sheet.getSheetName()).append("\n");
                int maxRow = Math.min(sheet.getLastRowNum(), 300);
                for (int r = 0; r <= maxRow; r++) {
                    Row row = sheet.getRow(r);
                    if (row == null) continue;
                    int maxCol = Math.min(row.getLastCellNum(), 30);
                    for (int c = 0; c < maxCol; c++) {
                        Cell cell = row.getCell(c);
                        String value = cell == null ? "" : formatter.formatCellValue(cell);
                        if (!value.isBlank()) sb.append(value).append(c + 1 < maxCol ? "\t" : "");
                    }
                    sb.append("\n");
                }
                sb.append("\n");
            }
            return sb.toString();
        }
    }

    private String describeImage(MultipartFile file, String ext) throws Exception {
        MimeType mimeType = switch (ext) {
            case "png" -> MimeTypeUtils.IMAGE_PNG;
            case "gif" -> MimeTypeUtils.IMAGE_GIF;
            case "webp" -> MimeTypeUtils.parseMimeType("image/webp");
            default -> MimeTypeUtils.IMAGE_JPEG;
        };
        byte[] bytes = file.getBytes();
        return chatClient.prompt()
                .system("你是企业数据助手。请识别图片中的文字、表格和关键数字，用中文输出结构清晰的文本；不要编造图片中没有的内容。")
                .user(u -> u.text("请识别这张图片，并提取可用于后续问答的信息。")
                        .media(mimeType, new ByteArrayResource(bytes)))
                .call()
                .content();
    }

    private boolean isImage(String ext) {
        return "png".equals(ext) || "jpg".equals(ext) || "jpeg".equals(ext)
                || "gif".equals(ext) || "webp".equals(ext);
    }

    private boolean isExcel(String ext) {
        return "xlsx".equals(ext) || "xls".equals(ext);
    }

    private String extension(String name) {
        int i = name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase(Locale.ROOT);
    }
}
