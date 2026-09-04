export const requestValue = <T>(request: IDBRequest<T>) => new Promise<T>((resolve, reject) => {
  request.onsuccess = () => resolve(request.result)
  request.onerror = () => reject(request.error || new Error('Ошибка IndexedDB'))
})

export const transactionDone = (transaction: IDBTransaction) => new Promise<void>((resolve, reject) => {
  transaction.oncomplete = () => resolve()
  transaction.onabort = () => reject(transaction.error || new Error('Транзакция IndexedDB отменена'))
  transaction.onerror = () => reject(transaction.error || new Error('Ошибка транзакции IndexedDB'))
})
