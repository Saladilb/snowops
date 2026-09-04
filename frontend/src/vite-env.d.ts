/// <reference types="vite/client" />

interface ImportMetaEnv {
  readonly VITE_ENABLE_MEDIA_CAPTURE?: string
  readonly VITE_ENABLE_TEST_ROUTE?: string
  readonly VITE_PRODUCT_MODE?: 'PILOT_CORE' | 'FULL'
  readonly VITE_TILE_URL?: string
  readonly VITE_TILE_ATTRIBUTION?: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}
