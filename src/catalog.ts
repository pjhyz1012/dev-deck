import {
  Braces,
  GitCompareArrows,
  Hash,
  Code,
  ListTree,
  Clock3,
  Database,
  Binary,
  Link2,
  Fingerprint,
  ListFilter,
  Languages,
  CodeXml,
  ListOrdered,
} from '@lucide/vue'
import type { ToolId } from './transforms'
import {
  siGitlab,
  siJenkins,
  siJira,
  siConfluence,
  siGrafana,
  siKibana,
  siDocker,
  siSonarqube,
  siPostman,
  siSwagger,
} from 'simple-icons'
export const logos = new Map(
  [
    siGitlab,
    siJenkins,
    siJira,
    siConfluence,
    siGrafana,
    siKibana,
    siDocker,
    siSonarqube,
    siPostman,
    siSwagger,
  ].map((icon) => [icon.title, icon]),
)
export const catalog = {
  json: { name: 'JSON 格式化', icon: Braces, color: '#3567f7', hint: '粘贴 JSON 对象或数组' },
  time: { name: '时间戳转换', icon: Clock3, color: '#8b54dd', hint: '输入 10 位或 13 位时间戳' },
  sql: { name: 'SQL 格式化', icon: Database, color: '#0aab89', hint: '输入 SQL 语句' },
  base64: { name: 'Base64 编解码', icon: Binary, color: '#ec8a24', hint: '输入 UTF-8 文本或 Base64' },
  url: { name: 'URL 编解码', icon: Link2, color: '#1c9dc7', hint: '输入 URL 参数值' },
  uuid: { name: 'UUID 生成', icon: Fingerprint, color: '#e45d81', hint: '输入生成数量，默认 1' },
  lines: { name: '文本去重排序', icon: ListFilter, color: '#3567f7', hint: '每行一项' },
  unicode: {
    name: 'Unicode 转换',
    icon: Languages,
    color: '#8b54dd',
    hint: '输入文本或 Unicode 转义序列',
  },
  xml: { name: 'XML 格式化', icon: CodeXml, color: '#0aab89', hint: '输入 XML 文档，输出不含 XML 声明' },
  list: {
    name: 'SQL IN 生成',
    icon: ListOrdered,
    color: '#ec8a24',
    hint: '每行一个值，忽略空行及行首尾空格',
  },
  diff: { name: 'JSON / 文本对比', icon: GitCompareArrows, color: '#9460de', hint: '输入原始内容' },
  hex: { name: 'Hex 编解码', icon: Hash, color: '#0aab89', hint: '输入 UTF-8 文本或十六进制字节' },
  html: { name: 'HTML 转义', icon: Code, color: '#3567f7', hint: '输入文本或 HTML 基础实体' },
  query: {
    name: 'URL 参数转换',
    icon: ListTree,
    color: '#de7c28',
    hint: '输入 URL、查询参数或 JSON 参数对象',
  },
} satisfies Record<ToolId, unknown>
export const toolIds = Object.keys(catalog) as ToolId[]
export function isTool(key: string): key is ToolId {
  return Object.hasOwn(catalog, key)
}
