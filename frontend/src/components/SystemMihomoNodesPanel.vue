<template>
  <section v-loading="loading && activeTab !== 'basic'" class="nodes-panel">
    <div class="nodes-tabs-scroll">
      <el-segmented v-model="activeTab" :options="tabOptions" class="nodes-segmented-tabs" block aria-label="代理管理分类" />
    </div>
    <div v-if="activeTab !== 'basic'" class="nodes-refresh-toolbar">
      <el-button :loading="loading" @click="load">刷新</el-button>
    </div>

    <section v-if="hasBasic" v-show="activeTab === 'basic'" class="nodes-tab-panel" role="tabpanel" aria-label="基础配置">
      <el-alert type="info" :closable="false" title="节点管理使用已保存的代理连接。修改代理入口、控制地址或密钥后，请先保存代理配置。" />
      <slot />
    </section>

    <section
      v-show="activeTab === 'groups'"
      id="mihomo-panel-groups"
      class="nodes-tab-panel"
      role="tabpanel"
      aria-label="备用节点组"
      tabindex="0"
    >
      <div class="tab-panel-heading">
        <div>
          <h4>节点组</h4>
          <p>为代理组配置轮换节点、Mihomo 受控组和代理入口。</p>
        </div>
        <el-button type="primary" @click="newGroup">新增节点组</el-button>
      </div>

      <el-alert
        title="节点组只能选择受控 Selector 组中的具体节点；左侧排列顺序用于节点轮换。"
        type="info"
        :closable="false"
        show-icon
      />

      <div v-if="groups.length" class="group-list">
        <article v-for="group in groups" :key="group.id" class="group-card">
          <div class="group-card-main">
            <span class="group-mark" aria-hidden="true">↻</span>
            <div class="group-card-content">
              <strong>{{ group.name }}</strong>
              <div class="group-card-details">
                <span><small>受控组</small><b>{{ group.controlGroup }}</b></span>
                <span><small>已选节点</small><b>{{ group.nodes.length }} 个</b></span>
                <span><small>代理入口</small><b>{{ group.proxyUrl }}</b></span>
              </div>
            </div>
          </div>
          <div class="group-card-actions">
            <el-button size="small" type="primary" plain @click="editGroup(group)">
              配置
            </el-button>
            <el-button size="small" type="danger" plain @click="removeGroup(group)">
              删除
            </el-button>
          </div>
        </article>
      </div>
      <el-empty v-else description="尚未创建节点组" :image-size="54">
        <el-button type="primary" @click="newGroup">新增节点组</el-button>
      </el-empty>
    </section>

    <section
      v-show="activeTab === 'nodes'"
      id="mihomo-panel-nodes"
      class="nodes-tab-panel"
      role="tabpanel"
      aria-label="全部具体节点"
      tabindex="0"
    >
      <div class="all-nodes-toolbar">
        <div>
          <h4>全部节点</h4>
          <p>查看控制器中的具体节点并测试连通性。</p>
        </div>
        <el-input
          v-model="nodeSearch"
          clearable
          class="node-search"
          placeholder="搜索节点名称或协议"
          aria-label="搜索全部节点"
        />
      </div>

      <el-table
        :data="visibleNodes"
        max-height="440"
        empty-text="控制器尚未返回具体节点"
        class="all-nodes-table"
      >
        <el-table-column prop="name" label="节点名称" min-width="220" />
        <el-table-column prop="type" label="协议" width="110" />
        <el-table-column label="检测结果" min-width="170">
          <template #default="{ row }">
            <div class="node-health-cell">
              <el-tag :type="nodeHealthType(row)" effect="light">
                {{ nodeHealthLabel(row) }}
              </el-tag>
              <small v-if="row.checkedAt">{{ formatTime(row.checkedAt) }}</small>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="100" align="right">
          <template #default="{ row }">
            <el-button
              size="small"
              :disabled="Boolean(testing)"
              :loading="testing === row.name"
              @click="testNode(row.name)"
            >
              检测
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </section>

    <el-dialog
      v-model="editorOpen"
      :title="editingId ? '配置节点组' : '新增节点组'"
      width="min(920px, 96vw)"
      append-to-body
      destroy-on-close
      class="node-group-editor-dialog"
      top="1vh"
    >
      <div class="group-editor" v-loading="saving">
        <el-form label-position="top" class="group-editor-form">
          <div class="form-grid">
            <el-form-item label="节点组名称">
              <el-input
                v-model="draft.name"
                maxlength="100"
                placeholder="例如：香港与日本备用组"
              />
            </el-form-item>
            <el-form-item label="Mihomo 受控组">
              <el-select
                :model-value="draft.controlGroup"
                filterable
                class="full-width"
                placeholder="选择已有 Selector 组"
                @change="changeControlGroup"
              >
                <el-option
                  v-for="group in selectorGroups"
                  :key="group.name"
                  :value="group.name"
                  :label="group.name"
                />
              </el-select>
            </el-form-item>
            <el-form-item label="代理入口">
              <el-input v-model="draft.proxyUrl" placeholder="http://mihomo:7895" />
            </el-form-item>
          </div>
        </el-form>

        <div class="transfer-heading">
          <div>
            <h4>选择轮换节点</h4>
            <p>左侧是该组已选择的节点，右侧是所选受控组中的备选节点。</p>
          </div>
          <div class="latency-legend" aria-label="节点延迟颜色说明">
            <el-tag type="success" effect="plain">≤300 ms</el-tag>
            <el-tag type="warning" effect="plain">301–600 ms</el-tag>
            <el-tag type="danger" effect="plain">&gt;600 ms</el-tag>
            <el-tag type="info" effect="plain">未检测</el-tag>
          </div>
        </div>

        <div class="node-transfer">
          <section class="transfer-pane selected-pane" aria-label="已选择的节点">
            <header class="transfer-pane-header">
              <div>
                <strong>已选节点</strong>
                <small>顺序决定轮换次序</small>
              </div>
              <el-tag effect="plain">{{ draft.nodes.length }}</el-tag>
            </header>
            <div class="transfer-list">
              <article v-for="(name, index) in draft.nodes" :key="name" class="transfer-node">
                <el-checkbox
                  :model-value="selectedConfiguredNames.includes(name)"
                  :aria-label="`选择已选节点 ${name}`"
                  @change="(checked: string | number | boolean) => setConfiguredSelection(name, Boolean(checked))"
                />
                <span class="node-order">{{ index + 1 }}</span>
                <div class="transfer-node-info">
                  <strong>{{ name }}</strong>
                  <small v-if="nodeByName(name)">{{ nodeByName(name)?.type }}</small>
                  <small v-else>当前控制器未返回此节点</small>
                  <el-tag
                    :type="nodeHealthType(nodeByName(name))"
                    size="small"
                    effect="plain"
                    class="latency-tag"
                  >
                    {{ nodeHealthLabel(nodeByName(name)) }}
                  </el-tag>
                </div>
                <div class="node-order-actions">
                  <el-button
                    text
                    size="small"
                    :disabled="index === 0"
                    :aria-label="`上移 ${name}`"
                    @click="move(index, -1)"
                  >
                    ↑
                  </el-button>
                  <el-button
                    text
                    size="small"
                    :disabled="index === draft.nodes.length - 1"
                    :aria-label="`下移 ${name}`"
                    @click="move(index, 1)"
                  >
                    ↓
                  </el-button>
                </div>
              </article>
              <el-empty
                v-if="!draft.nodes.length"
                :image-size="42"
                description="还没有选择节点"
              />
            </div>
          </section>

          <div class="transfer-controls" aria-label="移动节点">
            <el-button
              type="primary"
              plain
              :disabled="!selectedAvailableNames.length || draft.nodes.length >= 100"
              @click="addSelectedNodes"
            >
              ← 加入已选
            </el-button>
            <el-button
              plain
              :disabled="!selectedConfiguredNames.length"
              @click="removeSelectedNodes"
            >
              移出已选 →
            </el-button>
          </div>

          <section class="transfer-pane available-pane" aria-label="备选节点">
            <header class="transfer-pane-header">
              <div>
                <strong>备选节点</strong>
                <small>来自当前受控组</small>
              </div>
              <el-tag effect="plain">{{ availableNodes.length }}</el-tag>
            </header>
            <el-input
              v-model="candidateSearch"
              clearable
              size="small"
              placeholder="搜索备选节点"
              aria-label="搜索备选节点"
            />
            <div class="transfer-list">
              <article v-for="node in availableNodes" :key="node.name" class="transfer-node">
                <el-checkbox
                  :model-value="selectedAvailableNames.includes(node.name)"
                  :aria-label="`选择备选节点 ${node.name}`"
                  @change="(checked: string | number | boolean) => setAvailableSelection(node.name, Boolean(checked))"
                />
                <div class="transfer-node-info">
                  <strong>{{ node.name }}</strong>
                  <small>{{ node.type }}</small>
                  <el-tag
                    :type="nodeHealthType(node)"
                    size="small"
                    effect="plain"
                    class="latency-tag"
                  >
                    {{ nodeHealthLabel(node) }}
                  </el-tag>
                </div>
              </article>
              <el-empty
                v-if="!availableNodes.length"
                :image-size="42"
                :description="draft.controlGroup ? '没有可添加的节点' : '请先选择受控组'"
              />
            </div>
          </section>
        </div>
      </div>

      <template #footer>
        <div class="editor-footer">
          <el-button :disabled="saving" @click="closeEditor">取消</el-button>
          <el-button type="primary" :loading="saving" :disabled="!canSave" @click="saveGroup">
            保存节点组
          </el-button>
        </div>
      </template>
    </el-dialog>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, useSlots } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { settingApi, type CrawlerProxy, type MihomoNodeGroup as SavedGroup, type MihomoProxyNode } from '@/api/settingApi'
import { parseProxyAddress, formatProxyAddress } from '@/utils/proxyAddress'
const props = defineProps<{ proxy: Pick<CrawlerProxy, 'id' | 'host' | 'port'> }>()
interface MihomoNode { name: string; type: string; alive?: boolean; delay?: number; checkedAt?: string }
interface MihomoCatalog { groups: { name: string; nodes: string[] }[]; nodes: MihomoNode[] }
interface MihomoNodeGroupPayload { name: string; controlGroup: string; proxyUrl: string; nodes: string[] }
interface MihomoNodeGroup extends MihomoNodeGroupPayload { id: number }
const message = ElMessage
const confirm = async (text: string) => {
  try { await ElMessageBox.confirm(text, '删除节点组', { type: 'warning' }); return true } catch { return false }
}
const proxySettingsApi = {
  async mihomoCatalog(id: number) {
    const { data } = await settingApi.getMihomoNodes(id)
    const entries = Object.entries(data.proxies)
    const concrete = ([name, node]: [string, MihomoProxyNode]) => !node.all && !['DIRECT', 'REJECT', 'REJECT-DROP', 'PASS', 'COMPATIBLE'].includes(node.type.toUpperCase()) && !['DIRECT', 'REJECT', 'REJECT-DROP', 'PASS', 'COMPATIBLE'].includes(name.toUpperCase())
    return {
      groups: entries.filter(([, node]) => node.type === 'Selector').map(([name, node]) => ({ name, nodes: node.all || [] })),
      nodes: entries.filter(concrete).map(([name, node]) => {
        const last = node.history?.[node.history.length - 1]
        return { name, type: node.type, alive: node.alive ?? (last ? last.delay > 0 : undefined), delay: last?.delay, checkedAt: last?.time }
      }),
    }
  },
  async mihomoGroups(id: number) {
    const { data } = await settingApi.getMihomoGroups(id)
    return data.map((group: SavedGroup) => ({ ...group, proxyUrl: formatProxyAddress(group.host, group.port) }))
  },
  async createMihomoGroup(id: number, draft: MihomoNodeGroupPayload) { return saveNodeGroup(id, null, draft) },
  async updateMihomoGroup(id: number, groupId: number, draft: MihomoNodeGroupPayload) { return saveNodeGroup(id, groupId, draft) },
  async deleteMihomoGroup(id: number, groupId: number) { return settingApi.deleteMihomoGroup(id, groupId) },
  async mihomoDelay(id: number, name: string) {
    const { data } = await settingApi.testMihomoNode(id, name)
    return { delay: data.delay, alive: true, checkedAt: new Date().toISOString() }
  },
}
function saveNodeGroup(id: number, groupId: number | null, draft: MihomoNodeGroupPayload) {
  const { host, port, username, password } = parseProxyAddress(draft.proxyUrl)
  if (username || password) throw new Error('备用组入口使用系统代理的认证，请勿在地址中填写凭据')
  return settingApi.saveMihomoGroup(id, groupId, { name: draft.name, controlGroup: draft.controlGroup, host, port, nodes: [...draft.nodes] })
}

type NodeTab = 'basic' | 'groups' | 'nodes'
const hasBasic = Boolean(useSlots().default)

const loading = ref(false)
const saving = ref(false)
const testing = ref('')
const activeTab = ref<NodeTab>(hasBasic ? 'basic' : 'groups')
const nodeSearch = ref('')
const candidateSearch = ref('')
const groups = ref<MihomoNodeGroup[]>([])
const catalog = ref<MihomoCatalog>({ groups: [], nodes: [] })
const tabOptions = computed(() => [
  ...(hasBasic ? [{ label: '基础配置', value: 'basic' }] : []),
  { label: `节点组（${groups.value.length}）`, value: 'groups' },
  { label: `全部节点（${catalog.value.nodes.length}）`, value: 'nodes' },
])
const editorOpen = ref(false)
const editingId = ref<number>()
const selectedConfiguredNames = ref<string[]>([])
const selectedAvailableNames = ref<string[]>([])
const draft = ref<MihomoNodeGroupPayload>({
  name: '',
  controlGroup: '',
  proxyUrl: formatProxyAddress(props.proxy.host, props.proxy.port),
  nodes: [],
})

const selectorGroups = computed(() => catalog.value.groups)
const controlGroupMembers = computed(() => new Set(
  catalog.value.groups.find(group => group.name === draft.value.controlGroup)?.nodes || [],
))
const availableNodes = computed(() => {
  const searchValue = candidateSearch.value.trim().toLocaleLowerCase()

  return catalog.value.nodes.filter(node => {
    if (!controlGroupMembers.value.has(node.name) || draft.value.nodes.includes(node.name)) {
      return false
    }

    return !searchValue || `${node.name} ${node.type}`.toLocaleLowerCase().includes(searchValue)
  })
})
const visibleNodes = computed(() => {
  const searchValue = nodeSearch.value.trim().toLocaleLowerCase()
  if (!searchValue) return catalog.value.nodes

  return catalog.value.nodes.filter(node =>
    `${node.name} ${node.type}`.toLocaleLowerCase().includes(searchValue),
  )
})
const canSave = computed(() => Boolean(
  draft.value.name.trim()
  && draft.value.controlGroup
  && draft.value.proxyUrl.trim()
  && draft.value.nodes.length > 0
  && draft.value.nodes.length <= 100,
))

const error = (cause: any) => message.error(cause.response?.data?.message || cause.message || 'Mihomo 操作失败')

async function load() {
  loading.value = true
  try {
    const [nodes, savedGroups] = await Promise.all([
      proxySettingsApi.mihomoCatalog(props.proxy.id),
      proxySettingsApi.mihomoGroups(props.proxy.id),
    ])

    catalog.value = nodes
    groups.value = savedGroups
  } catch (cause) {
    error(cause)
  } finally {
    loading.value = false
  }
}

function newGroup() {
  editingId.value = undefined
  draft.value = {
    name: '',
    controlGroup: '',
    proxyUrl: formatProxyAddress(props.proxy.host, props.proxy.port),
    nodes: [],
  }
  selectedConfiguredNames.value = []
  selectedAvailableNames.value = []
  candidateSearch.value = ''
  editorOpen.value = true
}

function editGroup(group: MihomoNodeGroup) {
  editingId.value = group.id
  draft.value = {
    name: group.name,
    controlGroup: group.controlGroup,
    proxyUrl: group.proxyUrl,
    nodes: [...group.nodes],
  }
  selectedConfiguredNames.value = []
  selectedAvailableNames.value = []
  candidateSearch.value = ''
  editorOpen.value = true
}

function closeEditor() {
  editorOpen.value = false
  selectedConfiguredNames.value = []
  selectedAvailableNames.value = []
}

function changeControlGroup(value: string) {
  if (draft.value.controlGroup === value) return

  draft.value.controlGroup = value
  draft.value.nodes = []
  selectedConfiguredNames.value = []
  selectedAvailableNames.value = []
  candidateSearch.value = ''
}

function setSelection(selection: typeof selectedAvailableNames, name: string, checked: boolean) {
  if (checked && !selection.value.includes(name)) {
    selection.value = [...selection.value, name]
  } else if (!checked) {
    selection.value = selection.value.filter(item => item !== name)
  }
}

function setAvailableSelection(name: string, checked: boolean) {
  setSelection(selectedAvailableNames, name, checked)
}

function setConfiguredSelection(name: string, checked: boolean) {
  setSelection(selectedConfiguredNames, name, checked)
}

function addSelectedNodes() {
  const additions = selectedAvailableNames.value
    .filter(name => controlGroupMembers.value.has(name) && !draft.value.nodes.includes(name))
  draft.value.nodes = [...draft.value.nodes, ...additions].slice(0, 100)
  selectedAvailableNames.value = []
}

function removeSelectedNodes() {
  const removals = new Set(selectedConfiguredNames.value)
  draft.value.nodes = draft.value.nodes.filter(name => !removals.has(name))
  selectedConfiguredNames.value = []
}

function move(index: number, direction: number) {
  const nodes = [...draft.value.nodes]
  const target = index + direction
  if (target < 0 || target >= nodes.length) return

  const current = nodes[index]
  nodes[index] = nodes[target]
  nodes[target] = current
  draft.value.nodes = nodes
}

function nodeByName(name: string) {
  return catalog.value.nodes.find(item => item.name === name)
}

function nodeHealthLabel(node?: MihomoNode) {
  if (!node) return '无节点数据'
  if (node.alive === false) return '检测失败'
  if (node.delay != null && Number.isFinite(node.delay) && node.delay >= 0) {
    return `${node.delay} ms`
  }
  return node.alive === true ? '可用' : '未检测'
}

function nodeHealthType(node?: MihomoNode): 'success' | 'warning' | 'danger' | 'info' {
  if (!node) return 'info'
  if (node.alive === false) return 'danger'
  if (node.delay == null || !Number.isFinite(node.delay) || node.delay < 0) return 'info'
  if (node.delay <= 300) return 'success'
  if (node.delay <= 600) return 'warning'
  return 'danger'
}

function formatTime(value?: string | null) {
  return value ? new Date(value).toLocaleString('zh-CN', { hour12: false }) : '—'
}

async function saveGroup() {
  if (!canSave.value || saving.value) return

  saving.value = true
  try {
    if (editingId.value) {
      await proxySettingsApi.updateMihomoGroup(props.proxy.id, editingId.value, draft.value)
    } else {
      await proxySettingsApi.createMihomoGroup(props.proxy.id, draft.value)
    }

    closeEditor()
    message.success('节点组已保存')
    await load()
  } catch (cause) {
    error(cause)
  } finally {
    saving.value = false
  }
}

async function removeGroup(group: MihomoNodeGroup) {
  if (!await confirm(`删除节点组“${group.name}”？`)) return

  try {
    await proxySettingsApi.deleteMihomoGroup(props.proxy.id, group.id)
    if (editingId.value === group.id) closeEditor()
    message.success('节点组已删除')
    await load()
  } catch (cause) {
    error(cause)
  }
}

async function testNode(name: string) {
  testing.value = name
  try {
    const result = await proxySettingsApi.mihomoDelay(props.proxy.id, name)
    const node = catalog.value.nodes.find(item => item.name === name)
    if (node) Object.assign(node, result)
  } catch (cause) {
    const node = catalog.value.nodes.find(item => item.name === name)
    if (node) Object.assign(node, { alive: false, delay: undefined, checkedAt: new Date().toISOString() })
    error(cause)
  } finally {
    testing.value = ''
  }
}

onMounted(load)
</script>

<style scoped>
:global(.node-group-editor-dialog){display:flex;flex-direction:column;height:98vh;height:98dvh;max-height:98vh;max-height:98dvh;margin-bottom:0;padding:0}
:global(.node-group-editor-dialog .el-dialog__header),:global(.node-group-editor-dialog .el-dialog__footer){flex:0 0 auto}
:global(.node-group-editor-dialog .el-dialog__header){padding:12px 60px 12px 20px}
:global(.node-group-editor-dialog .el-dialog__footer){padding:12px 20px}
:global(.node-group-editor-dialog .el-dialog__body){display:flex;flex:1;min-height:0;padding:12px 20px;overflow-y:auto;overscroll-behavior:contain}
.group-editor{display:flex;flex:1;flex-direction:column;min-width:0;min-height:0}
.group-editor-form,.transfer-heading{flex-shrink:0}
.group-editor-form :deep(.el-form-item){margin-bottom:10px}
.group-editor-form :deep(.el-form-item__label){margin-bottom:4px}
.group-editor-form :deep(.el-form-item__content){min-width:0}
.group-editor-form :deep(.el-input),.group-editor-form :deep(.el-select){width:100%}

.nodes-tabs-scroll { overflow-x: auto; padding: 3px; }
.nodes-segmented-tabs {
  --el-segmented-bg-color: var(--el-fill-color-light);
  --el-segmented-item-selected-bg-color: var(--el-bg-color);
  --el-segmented-item-selected-color: var(--el-color-primary);
  --el-border-radius-base: 10px;
  width: 100%; min-width: 420px; padding: 4px; box-shadow: none;
  background: var(--el-fill-color-light);
  border: 1px solid var(--el-border-color); border-radius: 13px;
}
.nodes-segmented-tabs :deep(.el-segmented__group) { width: 100%; }
.nodes-segmented-tabs :deep(.el-segmented__item) {
  flex: 1; min-width: 0; min-height: 40px; padding: 7px 12px;
  border: 0; background: transparent; box-shadow: none;
}
.nodes-segmented-tabs :deep(.el-segmented__item-selected) {
  border: 1px solid var(--el-border-color-lighter);
  box-shadow: var(--el-box-shadow-light); border-radius: 10px;
}
.nodes-segmented-tabs :deep(.el-segmented__item.is-selected) { font-weight: 700; }
.nodes-refresh-toolbar { display: flex; justify-content: flex-end; }
.nodes-panel :deep(.el-button + .el-button), .editor-footer :deep(.el-button + .el-button) { margin-left: 0; }
.nodes-panel :deep(.el-button), .editor-footer :deep(.el-button) { flex-shrink: 0; }
.editor-footer { flex-wrap: wrap; }

.nodes-panel {
  display: grid;
  min-width: 0;
  gap: 16px;
}

.nodes-panel-header,
.tab-panel-heading,
.all-nodes-toolbar,
.transfer-heading,
.transfer-pane-header,
.group-card,
.group-card-main,
.group-card-actions,
.transfer-node,
.transfer-node-info,
.editor-footer {
  display: flex;
  align-items: center;
}

.nodes-panel-header,
.tab-panel-heading,
.all-nodes-toolbar,
.transfer-heading {
  justify-content: space-between;
  gap: 16px;
}

.latency-legend {
  display: flex;
  flex: 0 0 auto;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: 6px;
}

.latency-legend :deep(.el-tag),
.latency-tag {
  font-variant-numeric: tabular-nums;
}

.nodes-panel-header h3,
.tab-panel-heading h4,
.all-nodes-toolbar h4,
.transfer-heading h4 {
  margin: 0;
  color: var(--el-text-color-primary);
}

.nodes-panel-description,
.tab-panel-heading p,
.all-nodes-toolbar p,
.transfer-heading p {
  margin: 5px 0 0;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.55;
}

.eyebrow {
  margin: 0 0 4px;
  color: var(--el-color-primary);
  font-size: 10px;
  font-weight: 750;
  letter-spacing: 0.13em;
}

.nodes-tab-panel:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: 2px;
}

.nodes-tab-panel {
  display: grid;
  min-width: 0;
  gap: 14px;
}

.group-list {
  display: grid;
  gap: 10px;
}

.group-card {
  min-width: 0;
  justify-content: space-between;
  gap: 14px;
  padding: 14px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 13px;
  background: var(--el-bg-color);
}

.group-card-main {
  min-width: 0;
  align-items: flex-start;
  gap: 12px;
}

.group-mark {
  display: grid;
  width: 36px;
  height: 36px;
  flex: 0 0 36px;
  place-items: center;
  border: 1px solid color-mix(in srgb, var(--el-color-primary) 20%, transparent);
  border-radius: 11px;
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary);
  font-size: 21px;
}

.group-card-content {
  display: grid;
  min-width: 0;
  gap: 10px;
}

.group-card-content > strong {
  overflow-wrap: anywhere;
  color: var(--el-text-color-primary);
  font-size: 14px;
}

.group-card-details {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px 18px;
}

.group-card-details span {
  display: grid;
  min-width: 0;
  gap: 3px;
}

.group-card-details small,
.group-card-details b {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.group-card-details small,
.node-health-cell small,
.transfer-pane-header small,
.transfer-node-info small {
  color: var(--el-text-color-secondary);
  font-size: 11px;
  line-height: 1.5;
}

.group-card-details b {
  color: var(--el-text-color-regular);
  font-size: 12px;
  font-weight: 550;
}

.group-card-actions {
  flex: 0 0 auto;
  gap: 7px;
}

.all-nodes-toolbar {
  align-items: flex-end;
}

.node-search {
  width: min(330px, 48%);
}

.all-nodes-table {
  width: 100%;
}

.node-health-cell {
  display: grid;
  justify-items: start;
  gap: 4px;
}

.transfer-heading {
  align-items: flex-end;
  margin-top: 2px;
}

.transfer-heading > span {
  flex: 0 0 auto;
  padding: 5px 9px;
  border-radius: 99px;
  background: var(--el-fill-color-light);
  color: var(--el-text-color-secondary);
  font-size: 11px;
}

.form-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 0 16px;
}

.full-width {
  width: 100%;
}

.node-transfer {
  display: grid;
  flex: 1;
  min-height: 180px;
  grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr);
  align-items: stretch;
  gap: 12px;
}

.transfer-pane {
  display: grid;
  min-width: 0;
  min-height: 0;
  grid-template-rows: auto minmax(0, 1fr);
  gap: 9px;
  padding: 12px;
  border: 1px solid var(--el-border-color);
  border-radius: 13px;
  background: var(--el-fill-color-lighter);
}

.available-pane {
  grid-template-rows: auto auto minmax(0, 1fr);
}

.transfer-pane-header {
  justify-content: space-between;
  gap: 8px;
}

.transfer-pane-header > div {
  display: grid;
  min-width: 0;
  gap: 2px;
}

.transfer-pane-header strong {
  color: var(--el-text-color-primary);
  font-size: 13px;
}

.transfer-list {
  min-width: 0;
  min-height: 0;
  overflow: auto;
  overscroll-behavior: contain;
  padding: 3px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 10px;
  background: var(--el-bg-color);
}

.transfer-node {
  min-width: 0;
  gap: 8px;
  padding: 8px 7px;
  border-bottom: 1px solid var(--el-border-color-extra-light);
}

.transfer-node:last-of-type {
  border-bottom: 0;
}

.transfer-node-info {
  flex: 1;
  min-width: 0;
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: 2px 6px;
}

.transfer-node-info strong {
  grid-column: 1 / -1;
  max-width: 100%;
  overflow: hidden;
  color: var(--el-text-color-primary);
  font-size: 12px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.transfer-node-info small {
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.transfer-node-info :deep(.latency-tag) {
  margin-top: 0;
  justify-self: end;
}

.node-order {
  display: grid;
  width: 22px;
  height: 22px;
  flex: 0 0 22px;
  place-items: center;
  border-radius: 7px;
  background: var(--el-fill-color-light);
  color: var(--el-text-color-secondary);
  font-size: 10px;
  font-variant-numeric: tabular-nums;
}

.node-order-actions {
  display: flex;
  flex: 0 0 auto;
  gap: 1px;
}

.node-order-actions :deep(.el-button) {
  min-width: 25px;
  height: 26px;
  padding: 0 5px;
}

.transfer-controls {
  display: grid;
  align-content: center;
  gap: 8px;
}

.transfer-controls :deep(.el-button) {
  margin: 0;
}

.editor-footer {
  justify-content: flex-end;
  gap: 8px;
}

@media (max-width: 720px) {
  :global(.node-group-editor-dialog) { height: auto; }
  :global(.node-group-editor-dialog .el-dialog__body) { display: block; }
  .group-editor { height: auto; }
  .form-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .node-transfer {
    grid-template-columns: minmax(0, 1fr);
  }

  .transfer-list {
    min-height: 180px;
    max-height: min(36vh, 420px);
    max-height: min(36dvh, 420px);
  }

  .transfer-controls {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .transfer-controls :deep(.el-button) {
    width: 100%;
    margin: 0;
  }
}

@media (max-width: 560px) {
  .nodes-panel-header,
  .tab-panel-heading,
  .all-nodes-toolbar {
    align-items: stretch;
    flex-direction: column;
  }

  .nodes-panel-header,
  .tab-panel-heading,
  .all-nodes-toolbar,
  .transfer-heading {
    gap: 10px;
  }

  .tab-panel-heading :deep(.el-button),
  .nodes-panel-header :deep(.el-button) {
    align-self: flex-start;
  }

  .node-search {
    width: 100%;
  }

  .group-card {
    align-items: flex-start;
    flex-direction: column;
  }

  .group-card-main {
    width: 100%;
  }

  .group-card-details {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .group-card-details span:last-child {
    grid-column: 1 / -1;
  }

  .group-card-actions {
    align-self: flex-end;
  }

  .form-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .transfer-heading {
    align-items: flex-start;
    flex-direction: column;
  }

  .latency-legend {
    justify-content: flex-start;
  }
}

@media (prefers-reduced-motion: reduce) {
}
</style>
