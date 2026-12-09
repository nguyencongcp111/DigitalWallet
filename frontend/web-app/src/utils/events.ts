/** Lets any page ask the notification bell to refresh (after UC10 / UC11 actions). */
const EVENT = 'dw:notifications-changed';

export const notifyNotificationsChanged = () => window.dispatchEvent(new Event(EVENT));

export const onNotificationsChanged = (fn: () => void) => {
  window.addEventListener(EVENT, fn);
  return () => window.removeEventListener(EVENT, fn);
};
