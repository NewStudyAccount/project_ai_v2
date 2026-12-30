export const homeRoutes = [
  {
    key: 'home',
    path: '/home',
    title: '首页',
    help: '查看当前系统的可用功能。',
    component: () => import('../../views/home/HomePage.vue'),
    passPage: false,
  },
] as const
