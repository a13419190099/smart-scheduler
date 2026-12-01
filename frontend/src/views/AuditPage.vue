<script setup>
import { ref, onMounted } from 'vue'
import http from '../api'

const rows = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(20)
const loading = ref(false)

async function load() {
  loading.value = true
  try {
    const data = await http.get('/api/audit-logs', { params: { page: page.value, size: size.value } })
    rows.value = data.records || []
    total.value = data.total || 0
  } catch (e) {} finally { loading.value = false }
}

onMounted(load)
</script>

<template>
  <div class="page-container">
    <div class="page-header"><h2>审计日志</h2></div>
    <div class="card">
      <el-table :data="rows" v-loading="loading" size="small" border stripe>
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="operation" label="操作" width="180" />
        <el-table-column prop="targetType" label="对象类型" width="120" />
        <el-table-column prop="targetId" label="对象ID" width="90" />
        <el-table-column prop="detailJson" label="详情" min-width="280" show-overflow-tooltip />
        <el-table-column prop="createdAt" label="时间" width="180" />
      </el-table>
      <el-pagination v-model:current-page="page" v-model:page-size="size" :total="total"
                     layout="total, prev, pager, next" style="margin-top:16px;justify-content:flex-end" @change="load" />
    </div>
  </div>
</template>
