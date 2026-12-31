export const homeRoutes = [
  {
    key: 'home',
    path: '/home',
    title: '首页',
    help: '查看博客内容统计概览与核心指标。',
    component: () => import('../../views/home/HomePage.vue'),
    passPage: false,
  },
] as const
