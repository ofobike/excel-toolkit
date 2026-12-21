package com.toolkit.excel.excel.controller;

import com.toolkit.excel.excel.entity.DictExampleDTO;

import cn.allbs.excel.annotation.ExportExcel;
import cn.allbs.excel.annotation.ImportExcel;
import cn.allbs.excel.annotation.Sheet;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.*;

/**
 * 字典转换功能示例控制器（Claude Code 生成版）
 * 演示如何使用 @ExcelDict + DictConverter 进行字典值/标签的双向转换
 */
@RestController
@RequestMapping("/api/dict-claude")
@CrossOrigin(origins = "*")
public class ClaudeCodeController {

    /**
     * 1. 导出字典转换示例
     * 数据中存储字典值(0/1/2)，导出到 Excel 时自动转换为字典标签(女/男/未知、正常/禁用/锁定)
     */
    @GetMapping("/export")
    @ExportExcel(
        name = "字典转换示例-Claude",
        sheets = @Sheet(sheetName = "用户信息")
    )
    public List<DictExampleDTO> exportDictExample(@RequestParam(defaultValue = "10") int count) {
        List<DictExampleDTO> list = new ArrayList<>();
        Random random = new Random();

        String[] departments = {"技术部", "市场部", "人事部", "财务部", "运营部"};
        String[] usernames = {"张三", "李四", "王五", "赵六", "钱七", "孙八", "周九", "吴十"};

        for (int i = 1; i <= count; i++) {
            DictExampleDTO dto = new DictExampleDTO();
            dto.setId((long) i);
            dto.setUsername(usernames[random.nextInt(usernames.length)] + i);
            dto.setSex(String.valueOf(random.nextInt(3))); // 0,1,2
            dto.setStatus(String.valueOf(random.nextInt(3))); // 0,1,2
            dto.setDepartment(departments[random.nextInt(departments.length)]);
            dto.setCreateTime(LocalDateTime.now().minusDays(random.nextInt(365)));
            dto.setRemark("这是 Claude Code 生成的测试数据 " + i);
            list.add(dto);
        }

        return list;
    }

    /**
     * 2. 导出字典转换模板（用于导入测试）
     * 导出包含示例数据的模板，展示导出时的字典转换效果
     */
    @GetMapping("/template")
    @ExportExcel(
        name = "字典转换导入模板-Claude",
        sheets = @Sheet(sheetName = "用户信息", clazz = DictExampleDTO.class)
    )
    public List<DictExampleDTO> downloadDictTemplate() {
        List<DictExampleDTO> list = new ArrayList<>();

        DictExampleDTO example1 = new DictExampleDTO();
        example1.setId(1L);
        example1.setUsername("张小花");
        example1.setSex("0");
        example1.setStatus("0");
        example1.setDepartment("技术部");
        example1.setCreateTime(LocalDateTime.now());
        example1.setRemark("女性用户示例");
        list.add(example1);

        DictExampleDTO example2 = new DictExampleDTO();
        example2.setId(2L);
        example2.setUsername("李强");
        example2.setSex("1");
        example2.setStatus("1");
        example2.setDepartment("市场部");
        example2.setCreateTime(LocalDateTime.now());
        example2.setRemark("男性用户示例");
        list.add(example2);

        DictExampleDTO example3 = new DictExampleDTO();
        example3.setId(3L);
        example3.setUsername("王系统");
        example3.setSex("2");
        example3.setStatus("2");
        example3.setDepartment("运营部");
        example3.setCreateTime(LocalDateTime.now());
        example3.setRemark("系统用户示例");
        list.add(example3);

        return list;
    }

    /**
     * 3. 导入字典转换示例
     * Excel 中填写的是字典标签(女/男/未知、正常/禁用/锁定)，导入时自动转换为字典值(0/1/2)
     */
    @PostMapping("/import")
    public ResponseEntity<?> importDictExample(@ImportExcel List<DictExampleDTO> users) {
        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        result.put("message", "字典转换导入成功（Claude）");
        result.put("count", users.size());

        List<Map<String, Object>> convertedData = new ArrayList<>();
        for (DictExampleDTO user : users) {
            Map<String, Object> item = new HashMap<>();
            item.put("id", user.getId());
            item.put("username", user.getUsername());
            item.put("sexValue", user.getSex());
            item.put("statusValue", user.getStatus());
            item.put("department", user.getDepartment());
            item.put("createTime", user.getCreateTime());
            item.put("remark", user.getRemark());
            convertedData.add(item);
        }

        result.put("data", convertedData);
        result.put("explanation", "Excel中的'女/男/未知'与'正常/禁用/锁定'已通过 DictConverter 自动转换为字典值'0/1/2'");
        return ResponseEntity.ok(result);
    }

    /**
     * 4. 查看字典配置
     */
    @GetMapping("/config")
    public ResponseEntity<?> getDictConfig() {
        Map<String, Object> result = new HashMap<>();

        Map<String, String> sexDict = new LinkedHashMap<>();
        sexDict.put("0", "女");
        sexDict.put("1", "男");
        sexDict.put("2", "未知");

        Map<String, String> statusDict = new LinkedHashMap<>();
        statusDict.put("0", "正常");
        statusDict.put("1", "禁用");
        statusDict.put("2", "锁定");

        Map<String, Map<String, String>> allDict = new LinkedHashMap<>();
        allDict.put("sys_user_sex", sexDict);
        allDict.put("sys_user_status", statusDict);

        result.put("success", true);
        result.put("dictionaries", allDict);
        result.put("message", "字典配置信息（Claude）");
        return ResponseEntity.ok(result);
    }
}

