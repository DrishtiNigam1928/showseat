// Where the frontend finds the backend.
//
// Through Docker Compose (http://localhost:3000) nginx forwards /api and /ws to the backend,
// so the defaults below are correct and you do not need to change anything.
//
// If you serve this folder on its own (for example `python3 -m http.server 5500`) while the
// backend runs on port 8080, uncomment the next line:
//   window.SHOWSEAT = { apiBase: 'http://localhost:8080' };
window.SHOWSEAT = window.SHOWSEAT || { apiBase: '' };
