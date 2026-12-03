import { createContext, useContext } from 'react'

/**
 * Whether the device half of a merged view is present. The Web root supplies
 * it independently of the current instance session.
 */
export const VaultAvailabilityContext = createContext(false)

export const useVaultCapable = () => useContext(VaultAvailabilityContext)
