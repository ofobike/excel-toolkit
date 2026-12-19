package cn.allbs.excel.kit;

/**
 * 颜色工具类
 * <p>
 * 提供颜色解析和转换的通用方法
 * </p>
 *
 * @author ChenQi
 * @since 2025-11-26
 */
public final class ColorUtils {

    private ColorUtils() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * 将十六进制颜色字符串转换为 RGB 字节数组
     *
     * @param hexColor 十六进制颜色字符串（支持 #RRGGBB 或 RRGGBB 格式）
     * @return RGB 字节数组 [r, g, b]
     * @throws IllegalArgumentException 如果颜色格式无效
     */
    public static byte[] hexToRgb(String hexColor) {
        if (hexColor == null || hexColor.isEmpty()) {
            throw new IllegalArgumentException("Hex color string cannot be null or empty");
        }

        String hex = hexColor.startsWith("#") ? hexColor.substring(1) : hexColor;

        if (hex.length() != 6) {
            throw new IllegalArgumentException("Invalid hex color format: " + hexColor + ". Expected #RRGGBB or RRGGBB");
        }

        try {
            return new byte[]{
                (byte) Integer.parseInt(hex.substring(0, 2), 16),
                (byte) Integer.parseInt(hex.substring(2, 4), 16),
                (byte) Integer.parseInt(hex.substring(4, 6), 16)
            };
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid hex color value: " + hexColor, e);
        }
    }

    /**
     * 将十六进制颜色字符串转换为 java.awt.Color 对象
     *
     * @param hexColor 十六进制颜色字符串（支持 #RRGGBB 或 RRGGBB 格式）
     * @return java.awt.Color 对象
     * @throws IllegalArgumentException 如果颜色格式无效
     */
    public static java.awt.Color hexToColor(String hexColor) {
        byte[] rgb = hexToRgb(hexColor);
        return new java.awt.Color(
            rgb[0] & 0xFF,
            rgb[1] & 0xFF,
            rgb[2] & 0xFF
        );
    }

    /**
     * 将 RGB 值转换为十六进制颜色字符串
     *
     * r 红色分量 (0-255)
     * g 绿色分量 (0-255)
     * b 蓝色分量 (0-255)
     * @return 十六进制颜色字符串（#RRGGBB 格式）
     */
    public static String rgbToHex(int r, int g, int b) {
        return String.format("#%02X%02X%02X", r, g, b);
    }
}
