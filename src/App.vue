<script setup lang="ts">
import { onLaunch, onShow, onHide } from "@dcloudio/uni-app";
import { loadAccounts, resumeYuketang } from "@/features/yuketang/state";
onLaunch(() => {
  loadAccounts();
  console.log("App Launch");
});
onShow(() => {
  console.log("App Show");
  resumeYuketang();
});
onHide(() => {
  console.log("App Hide");
});
</script>
<style></style>
