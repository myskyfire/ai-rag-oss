import { notification } from "ant-design-vue";
import { h } from "vue";

/**
 * 将树形结构数据转平铺数组
 */
export function treeToArr(data, pid = null, res = []) {
  data.forEach((item) => {
    item.value = item.id;
    res.push(item);
    if (item.children && item.children.length !== 0) {
      treeToArr(item.children, item.id, res);
    }
  });
  return res;
}

/**
 * 将对象中 null 或空字符串替换为 "-"
 */
export function objNull(obj) {
  for (const key in obj) {
    if (obj[key] === null || obj[key] === "") {
      obj[key] = "-";
    }
  }
  return obj;
}

/**
 * 文件大小格式化
 */
export function formatFileSize(bytes) {
  if (bytes === 0) return "0 B";
  const k = 1024;
  const sizes = ["B", "KB", "MB", "GB"];
  const i = Math.floor(Math.log(bytes) / Math.log(k));
  return parseFloat((bytes / Math.pow(k, i)).toFixed(2)) + " " + sizes[i];
}

/**
 * 获取文件扩展名
 */
export function getFileExtension(filename) {
  return filename.split(".").pop().toLowerCase();
}

/**
 * 判断是否为支持的文件格式
 */
export function isSupportedFile(filename) {
  const supported = ["pdf", "doc", "docx", "txt", "md", "csv", "xlsx", "xls"];
  return supported.includes(getFileExtension(filename));
}
