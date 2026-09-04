import { requestValue, transactionDone } from './indexedDb'
import { createDriverCommandQueue, isValidCommand, type DriverCommandStore, type DriverLifecycleCommand } from './driverCommandQueueCore'

export type { DriverLifecycleCommand, DriverLifecycleCommandType } from './driverCommandQueueCore'

const DATABASE_NAME = 'snowops-driver-lifecycle-v2'
const STORE_NAME = 'commands'
const LEGACY_STORAGE_PREFIX = 'snowops-driver-command-v1:'

const openDatabase = () => new Promise<IDBDatabase>((resolve, reject) => {
  if (!('indexedDB' in window)) {
    reject(new Error('IndexedDB недоступен: команда паузы или завершения не может быть надёжно сохранена.'))
    return
  }
  const request = indexedDB.open(DATABASE_NAME, 1)
  request.onupgradeneeded = () => {
    const database = request.result
    if (!database.objectStoreNames.contains(STORE_NAME)) {
      database.createObjectStore(STORE_NAME, { keyPath: 'queueKey' })
    }
  }
  request.onsuccess = () => resolve(request.result)
  request.onerror = () => reject(request.error || new Error('Не удалось открыть хранилище команд водителя'))
})

const indexedDbStore: DriverCommandStore = {
  async get(queueKey) {
    const database = await openDatabase()
    try {
      const transaction = database.transaction(STORE_NAME, 'readonly')
      const value = await requestValue(transaction.objectStore(STORE_NAME).get(queueKey)) as DriverLifecycleCommand | undefined
      await transactionDone(transaction)
      return value
    } finally { database.close() }
  },
  async put(command) {
    const database = await openDatabase()
    try {
      const transaction = database.transaction(STORE_NAME, 'readwrite')
      transaction.objectStore(STORE_NAME).put(command)
      await transactionDone(transaction)
    } finally { database.close() }
  },
  async delete(queueKey) {
    const database = await openDatabase()
    try {
      const transaction = database.transaction(STORE_NAME, 'readwrite')
      transaction.objectStore(STORE_NAME).delete(queueKey)
      await transactionDone(transaction)
    } finally { database.close() }
  },
  async all() {
    const database = await openDatabase()
    try {
      const transaction = database.transaction(STORE_NAME, 'readonly')
      const values = await requestValue(transaction.objectStore(STORE_NAME).getAll()) as DriverLifecycleCommand[]
      await transactionDone(transaction)
      return values
    } finally { database.close() }
  },
}

const queue = createDriverCommandQueue(indexedDbStore)

/** Migrates commands written by v23. Failure is harmless because v24 never depends on localStorage. */
async function migrateLegacyCommand(queueKey?: string): Promise<void> {
  try {
    const keys: string[] = []
    for (let index = 0; index < localStorage.length; index += 1) {
      const storageKey = localStorage.key(index)
      if (storageKey?.startsWith(LEGACY_STORAGE_PREFIX)) keys.push(storageKey)
    }
    for (const storageKey of keys) {
      const legacyQueueKey = storageKey.slice(LEGACY_STORAGE_PREFIX.length)
      if (queueKey && legacyQueueKey !== queueKey) continue
      const raw = localStorage.getItem(storageKey)
      if (!raw) continue
      const value = JSON.parse(raw) as DriverLifecycleCommand
      if (isValidCommand(value, legacyQueueKey, Date.now()) && !(await queue.read(legacyQueueKey))) {
        await indexedDbStore.put(value)
      }
      localStorage.removeItem(storageKey)
    }
  } catch {
    // Privacy modes may deny localStorage. IndexedDB remains the only authoritative storage in v24.
  }
}

export async function readDriverCommand(queueKey: string) {
  await migrateLegacyCommand(queueKey)
  return queue.read(queueKey)
}

export async function readDriverRecoveryCommand(queueKey: string) {
  await migrateLegacyCommand(queueKey)
  return queue.recoveryRead(queueKey)
}

export async function enqueueDriverCommand(command: Omit<DriverLifecycleCommand, 'createdAt' | 'attempts'>) {
  await migrateLegacyCommand(command.queueKey)
  return queue.enqueue(command)
}

export const markDriverCommandAttempt = (command: DriverLifecycleCommand) => queue.markAttempt(command)
export const removeDriverCommand = (queueKey: string) => queue.remove(queueKey)
export async function pruneDriverCommands() {
  await migrateLegacyCommand()
  return queue.prune()
}
