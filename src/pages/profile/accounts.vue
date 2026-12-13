<template>
  <AccountSettings :visible="visible" :section="section" :domain="domain" />
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { onHide, onLoad, onShow } from '@dcloudio/uni-app'
import type { CredentialId } from '@/features/credentials'
import { domains, type Domain } from '@/features/yuketang/api'
import AccountSettings from './AccountSettings.vue'

const visible = ref(false)
const section = ref<CredentialId | 'rain'>()
const domain = ref<Domain>()
onLoad(query => {
  const requested = query?.section
  if (requested === 'school' || requested === 'charging' || requested === 'rain' || requested === 'chaoxing') {
    section.value = requested
  }
  domain.value = domains.find(item => item.host === query?.domain)?.host
})
onShow(() => { visible.value = true })
onHide(() => { visible.value = false })
</script>
