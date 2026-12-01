<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'

const question = ref('')
const asking = ref(false)
const history = ref([])
const health = ref(null)

// 预置示例问题，方便演示
const examples = [
  '每节课多长时间？一天排几大节？',
  '周六周日可以安排正常教学活动吗？',
  '同一间教室、同一时段，能排两门课吗？',
  '教师因调课需要使用教室，要提前多久申请？'
]

async function loadHealth() {
  try { health.value = await http.get('/api/ai/health') } catch (e) {}
}

async function ask(q) {
  // 事件对象也可能被传入（如 @click="ask" 忘写括号），做类型兜底
  const text = typeof q === 'string' ? q : question.value
  if (!text.trim()) return ElMessage.warning('请输入问题')
  asking.value = true
  history.value.unshift({ question: text, answer: '', loading: true,
                          citations: [], refused: false, mode: '' })
  // 关键：从响应式数组里取回对象再改。直接持有 unshift 前的普通对象引用，
  // 在某些 Vue 版本下修改不会触发视图更新（骨架屏一直转）。
  const item = history.value[0]
  question.value = ''
  try {
    const data = await http.post('/api/ai/ask', { question: text })
    item.answer = data.answer
    item.answerId = data.answerId
    item.citations = data.citations || []
    item.refused = data.refused
    item.mode = data.mode
  } catch (e) {
    item.answer = '回答失败，请重试'
  } finally {
    item.loading = false
    asking.value = false
  }
}

async function feedback(item, helpful) {
  try {
    await http.post('/api/ai/feedback', { answerId: item.answerId, helpful })
    ElMessage.success('感谢反馈')
  } catch (e) {}
}

onMounted(loadHealth)
</script>

<template>
  <div class="page-container">
    <div class="page-header">
      <h2>AI 排课规则问答</h2>
      <el-tag v-if="health" :type="health.status === 'UP' ? 'success' : 'warning'">
        {{ health.deepseekConfigured ? 'DeepSeek 已接入' : '模板降级模式' }} ·
        知识库 {{ health.knowledgeChunks }} 条 · {{ health.kbVersion }}
      </el-tag>
    </div>

    <div class="card" style="margin-bottom:16px">
      <el-input v-model="question" placeholder="输入排课规则问题，例如：每节课多长时间？"
                size="large" @keyup.enter="ask()">
        <template #append>
          <el-button type="primary" :loading="asking" @click="ask()">提问</el-button>
        </template>
      </el-input>
      <div style="margin-top:12px">
        <span style="color:#909399;font-size:13px">试试：</span>
        <el-button v-for="ex in examples" :key="ex" size="small" link type="primary" @click="ask(ex)">{{ ex }}</el-button>
      </div>
    </div>

    <div class="card">
      <div v-if="!history.length" style="text-align:center;color:#c0c4cc;padding:60px 0">
        <p style="font-size:48px;margin:0">🤖</p>
        <p>基于教务规章知识库的 RAG 问答，回答附带条款出处</p>
      </div>
      <div v-for="(item, i) in history" :key="i" class="qa-item">
        <div class="q">🙋 {{ item.question }}</div>
        <div class="a">
          <el-skeleton v-if="item.loading" :rows="3" animated />
          <template v-else>
            <el-alert v-if="item.refused" type="warning" :closable="false"
                      title="该问题超出知识库范围" style="margin-bottom:10px" />
            <p style="white-space:pre-wrap;line-height:1.7;margin:0">{{ item.answer }}</p>
            <div v-if="item.citations.length" style="margin-top:12px">
              <span style="color:#909399;font-size:12px">引用条款：</span>
              <div v-for="c in item.citations" :key="c.clauseId" style="margin-top:4px">
                <el-link :href="c.sourceUrl" target="_blank" type="primary" style="font-size:12px">
                  {{ c.clauseId }}（相似度 {{ c.score }}）
                </el-link>
              </div>
            </div>
            <div style="margin-top:12px">
              <el-button size="small" @click="feedback(item, true)">有帮助</el-button>
              <el-button size="small" @click="feedback(item, false)">没帮到</el-button>
              <el-tag size="small" type="info" v-if="item.mode" style="margin-left:10px">{{ item.mode }}</el-tag>
            </div>
          </template>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.qa-item { padding: 16px 0; border-bottom: 1px solid #ebeef5; }
.qa-item:last-child { border-bottom: none; }
.q { font-weight: 600; margin-bottom: 12px; color: #303133; }
.a { background: #f5f7fa; border-radius: 8px; padding: 16px; margin-left: 24px; }
</style>
