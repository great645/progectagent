import { useState } from 'react';
import { useAuthStore } from '@/store/useAuthStore';

// Keep searches out of the URL and separate different employees and approval views.
export function useApprovalFilter<T extends string = string>(field: string, initial: T) {
  const user = useAuthStore(s => s.user?.userId);
  const key = ['approval', user, location.pathname, field].join(':');
  const [value, setValue] = useState<T>(() => {
    try { return (sessionStorage.getItem(key) as T | null) ?? initial; }
    catch { return initial; }
  });
  return [value, (next: T) => {
    setValue(next);
    try {
      if (next === initial) sessionStorage.removeItem(key);
      else sessionStorage.setItem(key, next);
    } catch { /* Storage may be disabled. The current page still works. */ }
  }] as const;
}
