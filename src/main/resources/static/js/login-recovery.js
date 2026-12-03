// The login form's CSRF cookie is read fresh at page load (see the inline script in login.html), which
// already covers most staleness. If it still goes bad before the form is submitted - most commonly right
// after signing out, or when another tab changes the session in the meantime - retry once with a freshly
// refreshed cookie instead of leaving the administrator stuck on a bare 403 page. Mirrors VibeDock's
// login-recovery.js, adapted to PlcDock's cookie-based CSRF token.
(() => {
  const form = document.querySelector('.auth-card');
  if (!form) return;
  let retried = false;

  form.addEventListener('submit', async event => {
    if (retried) { retried = false; return; } // let the already-refreshed retry go through as a normal submit
    event.preventDefault();
    const data = new FormData(form);
    let response;
    try {
      response = await fetch(form.action, { method: 'POST', body: data, credentials: 'same-origin' });
    } catch (error) {
      form.submit(); // offline or similar: fall back to a plain submit rather than get stuck
      return;
    }
    if (response.status === 403) {
      try {
        await fetch('/internal/session', { credentials: 'same-origin', cache: 'no-store' });
        const token = cookie('XSRF-TOKEN');
        if (token) {
          document.getElementById('csrf').value = token;
          retried = true;
          form.requestSubmit();
          return;
        }
      } catch (error) { /* fall through and reload instead */ }
      location.reload();
      return;
    }
    location.href = response.url;
  });
})();
