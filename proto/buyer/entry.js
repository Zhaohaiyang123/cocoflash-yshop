// Editable local-only design states; this file does not authenticate anyone.
const app = document.querySelector('#app');
let state = 'out';
const header = '<header class="mobile-top"><div class="brand-mark">C</div><div><b>可可闪电</b><div class="small">我的账户</div></div></header><div class="demo-strip">本地体验 · 示例页面</div>';
function render() {
  const login = state === 'login' || state === 'error';
  const messages = {signed:'您可以申请眼镜店或批发进货资格。',pending:'申请已提交，工作人员正在核对。',needs:'请补充经营证照照片后重新提交。'};
  const label = {signed:'申请进货资格',pending:'查看审核进度',needs:'查看原因并补充'};
  app.innerHTML = `<main class="mobile">${header}<div class="mobile-content">${login ? `<div class="page-intro"><button class="back" id="back">‹ 返回</button><h1>本地会员登录</h1><p>使用本机体验账号登录。</p></div><form class="mobile-card form-stack" id="login"><label>手机号<input type="tel" placeholder="请输入手机号" required></label><label>密码<input type="password" placeholder="请输入密码" required></label>${state === 'error' ? '<div class="error">登录失败，请检查手机号和密码后重试。</div>' : ''}<button class="primary full">登录</button><p class="small">此入口仅用于本地体验，正式小程序登录另行接入。</p></form>` : `<div class="entry-hero"><span class="eyebrow">我的账户</span><h1>欢迎来到可可闪电</h1><p>管理您的账户和进货资格。</p></div><section class="mobile-card">${state === 'out' ? '<h2>登录后查看账户</h2><p>登录后可以申请进货资格、查看申请进度。</p><button class="primary full" id="signin">会员登录</button>' : `<div class="account-row"><div><h2>本地体验会员</h2><span class="small">已登录</span></div><button id="logout">退出登录</button></div><div class="notice ${state === 'needs' ? 'warning' : ''}">${messages[state]}</div><button class="entry-link full" id="qualification"><span>${label[state]}</span><span>›</span></button>`}</section>`}</div></main>`;
  document.querySelector('#signin')?.addEventListener('click',()=>{state='login';render()});
  document.querySelector('#back')?.addEventListener('click',()=>{state='out';render()});
  document.querySelector('#logout')?.addEventListener('click',()=>{state='out';render()});
  document.querySelector('#qualification')?.addEventListener('click',()=>location.href='customer.html');
  document.querySelector('#login')?.addEventListener('submit',e=>{e.preventDefault();state='error';render()});
}
document.querySelectorAll('[data-state]').forEach(button=>button.addEventListener('click',()=>{state=button.dataset.state;render()}));
render();
