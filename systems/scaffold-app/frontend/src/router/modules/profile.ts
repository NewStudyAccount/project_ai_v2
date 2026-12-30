export const profileRoutes = [
  {
    key: 'profile',
    path: '/profile',
    title: '个人信息',
    help: '查看本人身份与授权。',
    component: () => import('../../views/profile/ProfilePage.vue'),
    passPage: false,
  },
] as const
