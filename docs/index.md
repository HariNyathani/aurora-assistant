---
layout: home
title: Aurora Documentation
---

<script setup>
import { onMounted } from 'vue'
import { withBase } from 'vitepress'

onMounted(() => {
  window.location.replace(withBase('/aurora/setup'))
})
</script>
