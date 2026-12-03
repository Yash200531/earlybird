// /live (issue #94): a filter applies as soon as it changes, and the list refreshes every minute, but never while
// you're typing a search, never in a background tab, and never over a change you haven't applied yet. Without
// JavaScript, the "Show jobs" button and the browser's reload do the same. Served from this site, so the CSP holds.
// Only the first page refreshes (issue #169): new jobs push the older pages' rows along, so one would shift under you.
(() => {
  const form = document.querySelector('.filter-bar');
  const main = document.getElementById('content');
  const refresh = main === null || main.dataset.refresh !== 'false';
  let unsaved = false;
  if (form) {
    form.querySelectorAll('select').forEach(select => select.addEventListener('change', () => form.submit()));
    form.addEventListener('input', event => {
      if (event.target.name === 'q') {
        unsaved = true;
      }
    });
  }
  setInterval(() => {
    const typing = form !== null && form.contains(document.activeElement);
    if (refresh && !unsaved && !typing && document.visibilityState === 'visible') {
      location.reload();
    }
  }, 60000);
})();
