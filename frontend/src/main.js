import { createApp } from 'vue'
import './style.css'

function mountPage({ default: component }) {
  createApp(component).mount('#app')
}

if (new URLSearchParams(window.location.search).get('demo') === '1') {
  document.title = 'PDS 다이어리 · 공개 예시'
  import('./PublicDemo.vue').then(mountPage)
} else {
  import('./App.vue').then(mountPage)
}
