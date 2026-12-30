import { defineStore, storeToRefs } from 'pinia'
import { shallowRef, watch } from 'vue'
import { getFileOptions } from '../../api/oss/file'
import type { StorageOption } from '../../types/oss/common'
import { pinia } from '../pinia'
import { context } from '../workspace'

const useStorageStore = defineStore('oss.storage', () => {
  const defaultStorage = shallowRef<StorageOption>()

  watch(() => context.value?.memberId, () => {
    defaultStorage.value = undefined
  }, { flush: 'sync' })

  async function refreshStorageOptions() {
    const memberId = context.value?.memberId
    const { storages } = await getFileOptions()
    if (memberId === context.value?.memberId) {
      defaultStorage.value = storages.find(storage => storage.isDefault)
    }
    return storages
  }

  return { defaultStorage, refreshStorageOptions }
})

const storage = useStorageStore(pinia)
export const { defaultStorage } = storeToRefs(storage)
export const { refreshStorageOptions } = storage
