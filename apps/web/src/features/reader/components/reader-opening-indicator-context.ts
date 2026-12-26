import { createContext, useContext } from 'react'

export const ReaderOpeningIndicatorContext = createContext(true)

export function useReaderOpeningIndicator() {
  return useContext(ReaderOpeningIndicatorContext)
}
