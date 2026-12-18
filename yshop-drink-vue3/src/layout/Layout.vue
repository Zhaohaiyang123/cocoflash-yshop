<script lang="tsx">
import { computed, defineComponent, onMounted, onUnmounted, unref } from 'vue'
import { useAppStore } from '@/store/modules/app'
import { Backtop } from '@/components/Backtop'
import { Setting } from '@/layout/components/Setting'
import { useRenderLayout } from './components/useRenderLayout'
import { useDesign } from '@/hooks/web/useDesign'

const { getPrefixCls } = useDesign()

const prefixCls = getPrefixCls('layout')

const appStore = useAppStore()

// 是否是移动端
const mobile = computed(() => appStore.getMobile)

// 菜单折叠
const collapse = computed(() => appStore.getCollapse)

const layout = computed(() => appStore.getLayout)

const handleClickOutside = () => {
  appStore.setCollapse(true)
}

const renderLayout = () => {
  switch (unref(layout)) {
    case 'classic':
      const { renderClassic } = useRenderLayout()
      return renderClassic()
    case 'topLeft':
      const { renderTopLeft } = useRenderLayout()
      return renderTopLeft()
    case 'top':
      const { renderTop } = useRenderLayout()
      return renderTop()
    case 'cutMenu':
      const { renderCutMenu } = useRenderLayout()
      return renderCutMenu()
    default:
      break
  }
}

export default defineComponent({
  name: 'Layout',
  setup() {
    const cocoEnabled = import.meta.env.VITE_COCOFLASH_CATALOG === 'true'
    onMounted(() => { if (cocoEnabled) document.body.classList.add('coco-theme') })
    onUnmounted(() => { if (cocoEnabled) document.body.classList.remove('coco-theme') })
    return () => (
      <section class={[prefixCls, `${prefixCls}__${layout.value}`, 'w-[100%] h-[100%] relative', { 'coco-layout': import.meta.env.VITE_COCOFLASH_CATALOG === 'true' }]}>
        {mobile.value && !collapse.value ? (
          <div
            class="absolute left-0 top-0 z-99 h-full w-full bg-[var(--el-color-black)] opacity-30"
            onClick={handleClickOutside}
          ></div>
        ) : undefined}

        {renderLayout()}

        <Backtop></Backtop>

        {import.meta.env.VITE_COCOFLASH_CATALOG !== 'true' ? <Setting></Setting> : undefined}
      </section>
    )
  }
})
</script>

<style lang="scss" scoped>
.coco-layout {
  --left-menu-bg-color: #fff;
  --left-menu-bg-light-color: #f8f8fd;
  --left-menu-bg-active-color: #f0efff;
  --left-menu-collapse-bg-active-color: #f0efff;
  --app-content-bg-color: #f5f6fa;
  --left-menu-text-color: #71798d;
  --left-menu-text-active-color: #6153c9;
  --logo-title-text-color: #424872;
  --el-color-primary: #6153c9;
  color: #303449;
  :deep(.el-menu-item), :deep(.el-sub-menu__title) { border-radius: 8px; }
  :deep(.el-button) { border-radius: 8px; }
  :deep(.el-card) { border-radius: 10px; }
  :deep(.el-table) { --el-table-header-bg-color: #f8f8fc; }
}

$prefix-cls: #{$namespace}-layout;

.#{$prefix-cls} {
  background-color: var(--app-content-bg-color);
  :deep(.#{$elNamespace}-scrollbar__view) {
    height: 100% !important;
  }
}
</style>

<style lang="scss">
body.coco-theme {
  --el-color-primary: #6153c9;
  --el-color-primary-light-3: #9086d9;
  --el-color-primary-light-5: #b0a9e4;
  --el-color-primary-light-7: #d0cbed;
  --el-color-primary-light-8: #e0ddf3;
  --el-color-primary-light-9: #f0efff;
  --el-color-primary-dark-2: #4e43a1;
}
</style>
