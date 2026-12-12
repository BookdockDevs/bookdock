export interface BookdockLogoProps {
  className?: string
  /**
   * - `auto`: light surface in light mode, dark surface in dark mode (default)
   * - `on-dark`: always rendered on a dark badge/surface
   * - `inverted`: dark badge in light mode, light badge in dark mode
   */
  tone?: 'auto' | 'on-dark' | 'inverted'
}

const TONE_CLASSES = {
  auto: {
    main: 'fill-[#1e293b] dark:fill-[#f8fafc]',
    sub: 'fill-[#3b82b6] dark:fill-[#7dd3fc]',
    hull: 'fill-[#2b6cb0] dark:fill-[#38bdf8]',
  },
  'on-dark': {
    main: 'fill-[#f8fafc]',
    sub: 'fill-[#7dd3fc]',
    hull: 'fill-[#38bdf8]',
  },
  inverted: {
    main: 'fill-[#f8fafc] dark:fill-[#1e293b]',
    sub: 'fill-[#7dd3fc] dark:fill-[#3b82b6]',
    hull: 'fill-[#38bdf8] dark:fill-[#2b6cb0]',
  },
} as const

export default function BookdockLogo({ className = 'h-8 w-8', tone = 'auto' }: BookdockLogoProps) {
  const palette = TONE_CLASSES[tone]
  return (
    <svg viewBox="0 0 32 32" fill="none" className={className} aria-hidden="true">
      <path
        d="M15.2 3.2C15.2 2.4 16.1 2.0 16.8 2.5C22.4 6.6 25.6 12.2 25.3 18.8C25.3 19.5 24.6 20.0 23.9 19.9C20.8 19.3 17.8 19.4 15.2 20.0V3.2Z"
        className={palette.main}
      />
      <path
        d="M13.2 8.2C13.2 7.5 12.3 7.2 11.8 7.7C8.4 10.9 6.6 14.7 6.8 18.9C6.8 19.5 7.4 20.0 8.1 19.9C9.9 19.5 11.6 19.4 13.2 19.8V8.2Z"
        className={palette.sub}
      />
      <path
        d="M2.6 22.8C7.2 21.4 11.7 21.4 15.6 22.9C15.9 23.0 16.1 23.0 16.4 22.9C20.3 21.4 24.8 21.4 29.4 22.8C30.1 23.0 30.3 23.8 29.8 24.3C27.2 26.8 22.2 27.6 16.8 28.6C16.3 28.7 15.7 28.7 15.2 28.6C9.8 27.6 4.8 26.8 2.2 24.3C1.7 23.8 1.9 23.0 2.6 22.8Z"
        className={palette.hull}
      />
    </svg>
  )
}
