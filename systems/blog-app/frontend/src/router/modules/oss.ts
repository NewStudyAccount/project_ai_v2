export const ossRoutes = [
  {
    key: 'ossFile',
    path: '/oss/files',
    title: '文件管理',
    help: '上传、查询和管理公开文件，查看业务引用。',
    component: () => import('../../views/oss/file/FilePage.vue'),
    passPage: false,
  },
  {
    key: 'ossStorage',
    path: '/oss/storages',
    title: '存储配置',
    help: '维护 S3 兼容配置，指定新文件的默认存储。',
    component: () => import('../../views/oss/storage/StoragePage.vue'),
    passPage: false,
  },
] as const
