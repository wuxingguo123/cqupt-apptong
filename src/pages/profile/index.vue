<template>
  <AccountSettings :visible="visible" />
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { onHide, onShow } from '@dcloudio/uni-app'
import AccountSettings from './AccountSettings.vue'

const visible = ref(false)
onShow(() => { visible.value = true })
onHide(() => { visible.value = false })
</script>
