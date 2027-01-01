// The sign-in and delete form of /delete-account. Same-origin calls to the existing API only:
//   phone:  POST /api/v1/auth/otp/start, POST /api/v1/auth/otp/verify (no ageConfirmed, so it never creates an account)
//   e-mail: POST /api/v1/auth/email/login (+ /email/verify and /email/verify/resend when the address is unconfirmed),
//           POST /api/v1/auth/password/forgot and /password/reset when the password is forgotten
//   then:   GET, POST and DELETE /api/v1/me/deletion-request, and POST /api/v1/auth/logout when done.
// The session lives in this page's memory only (no cookie, no storage) and is signed out when the page is left.
// All text is set with textContent: nothing from the server or the user is parsed as HTML.
(function () {
  'use strict';

  var session = null; // { token, user }
  var phoneE164 = null;
  var phoneChallenge = null;
  var emailChallenge = null;
  var resetEmail = null;
  var timers = {};

  function $(id) { return document.getElementById(id); }

  function show(panel) {
    var panels = document.querySelectorAll('[data-panel]');
    for (var i = 0; i < panels.length; i++) {
      var name = panels[i].getAttribute('data-panel');
      panels[i].hidden = !(name === panel || (name === 'choose' && (panel === 'phone' || panel === 'email')));
    }
  }

  function say(text, kind) {
    var el = $('status');
    el.textContent = text || '';
    el.className = 'status' + (text ? ' ' + (kind || 'err') : '');
  }

  function busy(form, on) {
    var buttons = form.querySelectorAll('button');
    for (var i = 0; i < buttons.length; i++) {
      if (on) {
        buttons[i].setAttribute('data-was-disabled', buttons[i].disabled ? '1' : '');
        buttons[i].disabled = true;
      } else {
        buttons[i].disabled = buttons[i].getAttribute('data-was-disabled') === '1';
      }
    }
  }

  function api(method, path, body, token) {
    var headers = { 'Accept': 'application/json' };
    if (body !== undefined) { headers['Content-Type'] = 'application/json'; }
    if (token) { headers['Authorization'] = 'Bearer ' + token; }
    return fetch(path, {
      method: method, headers: headers, credentials: 'omit', cache: 'no-store',
      body: body === undefined ? undefined : JSON.stringify(body)
    }).then(function (res) {
      return res.text().then(function (text) {
        var data = null;
        if (text) { try { data = JSON.parse(text); } catch (e) { data = null; } }
        return { status: res.status, data: data, retryAfter: res.headers.get('Retry-After') };
      });
    }, function () {
      return { status: 0, data: null, retryAfter: null };
    });
  }

  function code(r) { return r.data && typeof r.data.code === 'string' ? r.data.code : ''; }

  function fieldError(r, field) {
    var errors = r.data && Array.isArray(r.data.errors) ? r.data.errors : [];
    for (var i = 0; i < errors.length; i++) {
      if (errors[i] && errors[i].field === field) { return errors[i]; }
    }
    return null;
  }

  function wait(r) {
    var seconds = parseInt(r.retryAfter, 10);
    if (!(seconds > 0)) { return 'Try again later.'; }
    var minutes = Math.ceil(seconds / 60);
    return seconds < 60 ? 'Try again in ' + seconds + ' seconds.'
      : 'Try again in ' + minutes + (minutes === 1 ? ' minute.' : ' minutes.');
  }

  // A message for every answer the sign-in and delete calls can give.
  function problem(r) {
    switch (code(r)) {
      case 'RATE_LIMITED': return 'Too many tries. ' + wait(r);
      case 'PHONE_CARRIER_NOT_SUPPORTED':
        return 'Codes can only be sent to Ethio telecom numbers. If your account uses Google, see "Signed in with Google?" below.';
      case 'PHONE_REGION_NOT_SUPPORTED':
        return 'Phone sign-in is for Ethiopian numbers. If your account uses Google, see "Signed in with Google?" below.';
      case 'OTP_INVALID':
        if (r.data && typeof r.data.attemptsRemaining === 'number') {
          return 'Wrong code. ' + r.data.attemptsRemaining + (r.data.attemptsRemaining === 1 ? ' try' : ' tries') + ' left.';
        }
        return 'This code no longer works. Ask for a new code.';
      case 'OTP_EXPIRED': return 'The code has expired. Ask for a new code.';
      case 'OTP_TOO_MANY_ATTEMPTS': return 'Too many wrong codes. Ask for a new code.';
      case 'ACCOUNT_SUSPENDED': return 'This account is suspended, so it cannot be deleted here. Write to us (see "Questions" below).';
      case 'INVALID_CREDENTIALS': return 'The e-mail address or password is wrong.';
      case 'ACCOUNT_LOCKED': return 'Too many wrong passwords. ' + wait(r) + ' Or reset your password.';
      case 'EMAIL_NOT_CONFIGURED': return 'E-mail is not available right now. Try again later.';
      case 'RESET_CODE_INVALID': return 'The code is wrong or has expired. Ask for a new code.';
      case 'FORBIDDEN': return 'This account cannot be deleted here. Write to us (see "Questions" below).';
      case 'UNAUTHENTICATED': return 'You are signed out. Sign in again.';
      default: break;
    }
    if (r.status === 0) { return 'No connection. Check your internet and try again.'; }
    if (r.status === 503) { return 'The service is busy. Try again in a few minutes.'; }
    if (r.status === 429) { return 'Too many tries. ' + wait(r); }
    return 'Something went wrong. Try again.';
  }

  function toE164(raw) {
    var d = (raw || '').replace(/[\s\-().]/g, '');
    if (d.indexOf('00') === 0) { d = '+' + d.slice(2); }
    if (d.charAt(0) === '+') { return /^\+[1-9][0-9]{6,14}$/.test(d) ? d : null; }
    if (/^0[79][0-9]{8}$/.test(d)) { return '+251' + d.slice(1); }
    if (/^[79][0-9]{8}$/.test(d)) { return '+251' + d; }
    if (/^251[79][0-9]{8}$/.test(d)) { return '+' + d; }
    return null;
  }

  function digits(value) { return (value || '').replace(/[^0-9]/g, ''); }

  // Enables a "Send a new code" button at the time the server allows it.
  function enableAt(buttonId, isoTime) {
    var button = $(buttonId);
    clearTimeout(timers[buttonId]);
    button.disabled = true;
    var at = isoTime ? Date.parse(isoTime) : NaN;
    var delay = isNaN(at) ? 60000 : Math.max(0, at - Date.now());
    timers[buttonId] = setTimeout(function () { button.disabled = false; }, Math.min(delay, 600000));
  }

  // ------------------------------------------------------------------ phone

  function startPhone(form) {
    busy(form, true);
    return api('POST', '/api/v1/auth/otp/start', { phoneNumber: phoneE164, channel: 'SMS' }).then(function (r) {
      busy(form, false);
      if (r.status === 202 && r.data) {
        phoneChallenge = r.data.challengeId;
        $('phone-shown').textContent = phoneE164;
        $('phone-code').value = '';
        show('phone-code');
        enableAt('phone-resend', r.data.resendAvailableAt);
        say('');
        $('phone-code').focus();
        return;
      }
      if (fieldError(r, 'phoneNumber')) { say('This is not a mobile number. Check it and try again.'); return; }
      say(problem(r));
    });
  }

  $('phone-form').addEventListener('submit', function (e) {
    e.preventDefault();
    phoneE164 = toE164($('phone').value);
    if (!phoneE164) { say('Enter your phone number, for example 0911 234 567.'); return; }
    startPhone(e.target);
  });

  $('phone-resend').addEventListener('click', function () { startPhone($('phone-code-form')); });
  $('phone-back').addEventListener('click', function () { say(''); show('phone'); $('phone').focus(); });

  $('phone-code-form').addEventListener('submit', function (e) {
    e.preventDefault();
    var value = digits($('phone-code').value);
    if (value.length < 4) { say('Enter the code from the SMS.'); return; }
    var form = e.target;
    busy(form, true);
    // No ageConfirmed: for a number without an account the server refuses instead of creating one.
    api('POST', '/api/v1/auth/otp/verify', { challengeId: phoneChallenge, code: value }).then(function (r) {
      busy(form, false);
      if (r.status === 200 && r.data) { signedIn(r.data); return; }
      if (fieldError(r, 'ageConfirmed')) {
        say('There is no Zekey account with this phone number, so there is nothing to delete.', 'ok');
        show('phone');
        return;
      }
      say(problem(r));
    });
  });

  // ------------------------------------------------------------------ e-mail

  function emailSignIn(email, password, form) {
    busy(form, true);
    return api('POST', '/api/v1/auth/email/login', { email: email, password: password }).then(function (r) {
      busy(form, false);
      if (r.status === 200 && r.data) { signedIn(r.data); return; }
      if (code(r) === 'EMAIL_NOT_VERIFIED' && r.data && r.data.challengeId) {
        emailChallenge = r.data.challengeId;
        $('email-code').value = '';
        show('email-code');
        enableAt('email-resend', r.data.resendAvailableAt);
        say('');
        $('email-code').focus();
        return;
      }
      if (fieldError(r, 'email')) { say('Enter a valid e-mail address.'); return; }
      say(problem(r));
    });
  }

  $('email-form').addEventListener('submit', function (e) {
    e.preventDefault();
    var email = $('email').value.trim();
    var password = $('password').value;
    if (!email || !password) { say('Enter your e-mail address and password.'); return; }
    emailSignIn(email, password, e.target);
  });

  $('email-code-form').addEventListener('submit', function (e) {
    e.preventDefault();
    var value = digits($('email-code').value);
    if (value.length < 4) { say('Enter the code from the e-mail.'); return; }
    var form = e.target;
    busy(form, true);
    api('POST', '/api/v1/auth/email/verify', { challengeId: emailChallenge, code: value }).then(function (r) {
      busy(form, false);
      if (r.status === 200 && r.data) { signedIn(r.data); return; }
      say(problem(r));
    });
  });

  $('email-resend').addEventListener('click', function () {
    var form = $('email-code-form');
    busy(form, true);
    api('POST', '/api/v1/auth/email/verify/resend', { challengeId: emailChallenge }).then(function (r) {
      busy(form, false);
      if (r.status === 202 && r.data) {
        emailChallenge = r.data.challengeId;
        enableAt('email-resend', r.data.resendAvailableAt);
        say('We sent a new code.', 'ok');
        return;
      }
      say(problem(r));
    });
  });

  $('forgot').addEventListener('click', function () {
    var email = $('email').value.trim();
    if (!email) { say('Enter your e-mail address first.'); $('email').focus(); return; }
    var form = $('email-form');
    busy(form, true);
    // Always 202 whether or not the address has an account: nothing is revealed here.
    api('POST', '/api/v1/auth/password/forgot', { email: email }).then(function (r) {
      busy(form, false);
      if (r.status === 202) {
        resetEmail = email;
        $('reset-code').value = '';
        $('new-password').value = '';
        show('reset');
        say('');
        $('reset-code').focus();
        return;
      }
      if (fieldError(r, 'email')) { say('Enter a valid e-mail address.'); return; }
      say(problem(r));
    });
  });

  $('reset-back').addEventListener('click', function () { say(''); show('email'); });

  $('reset-form').addEventListener('submit', function (e) {
    e.preventDefault();
    var value = digits($('reset-code').value);
    var password = $('new-password').value;
    if (value.length < 4) { say('Enter the code from the e-mail.'); return; }
    if (!password) { say('Choose a new password.'); return; }
    var form = e.target;
    busy(form, true);
    api('POST', '/api/v1/auth/password/reset', { email: resetEmail, token: value, newPassword: password })
      .then(function (r) {
        busy(form, false);
        if (r.status === 204) { $('password').value = password; return emailSignIn(resetEmail, password, form); }
        var weak = fieldError(r, 'newPassword');
        if (weak) { say(weak.message || 'Choose a longer, less common password.'); return; }
        say(problem(r));
      });
  });

  // ------------------------------------------------------------------ signed in

  function signedIn(auth) {
    session = { token: auth.accessToken, user: auth.user || {} };
    $('password').value = '';
    $('new-password').value = '';
    $('account-name').textContent = session.user.phoneNumberMasked || session.user.email || 'your account';
    $('confirm-box').checked = false;
    $('delete').disabled = true;
    show('account');
    say('');
    loadDeletion();
  }

  function expired() {
    session = null;
    show('phone');
    tab('phone');
    say('Your sign-in has expired. Sign in again.');
  }

  function formatDate(iso) {
    var d = new Date(iso);
    if (isNaN(d.getTime())) { return iso; }
    try { return d.toLocaleDateString(undefined, { year: 'numeric', month: 'long', day: 'numeric' }); }
    catch (e) { return d.toDateString(); }
  }

  function showPending(request) {
    $('account-confirm').hidden = true;
    $('account-pending').hidden = false;
    var processing = request.status === 'PROCESSING';
    $('pending-text').textContent = processing ? 'Your account is being deleted now.'
      : 'Your account will be deleted on ' + formatDate(request.scheduledPurgeAt) + '.';
    $('cancel-deletion').hidden = processing;
  }

  function showConfirm() {
    $('account-pending').hidden = true;
    $('account-confirm').hidden = false;
  }

  function loadDeletion() {
    return api('GET', '/api/v1/me/deletion-request', undefined, session.token).then(function (r) {
      if (r.status === 200 && r.data) { showPending(r.data); return; }
      if (r.status === 404) { showConfirm(); return; }
      if (r.status === 401) { expired(); return; }
      say(problem(r));
    });
  }

  $('confirm-box').addEventListener('change', function () { $('delete').disabled = !this.checked; });

  $('delete').addEventListener('click', function () {
    if (!session || !$('confirm-box').checked) { return; }
    var box = $('account-confirm');
    busy(box, true);
    api('POST', '/api/v1/me/deletion-request', { confirm: true }, session.token).then(function (r) {
      busy(box, false);
      if (r.status === 202 && r.data) {
        showPending(r.data);
        say('Done. Your account will be deleted on ' + formatDate(r.data.scheduledPurgeAt)
          + '. To cancel before then, sign in again.', 'ok');
        return;
      }
      if (code(r) === 'DELETION_PENDING') { loadDeletion(); return; }
      if (r.status === 401) { expired(); return; }
      say(problem(r));
    });
  });

  $('cancel-deletion').addEventListener('click', function () {
    if (!session) { return; }
    var box = $('account-pending');
    busy(box, true);
    api('DELETE', '/api/v1/me/deletion-request', undefined, session.token).then(function (r) {
      busy(box, false);
      if (r.status === 204) {
        $('confirm-box').checked = false;
        $('delete').disabled = true;
        showConfirm();
        say('Your account is kept. The deletion is cancelled.', 'ok');
        return;
      }
      if (r.status === 404) { showConfirm(); say('Nothing was waiting to be deleted.', 'ok'); return; }
      if (code(r) === 'DELETION_PENDING') { say('The deletion has already started and cannot be stopped.'); return; }
      if (r.status === 401) { expired(); return; }
      say(problem(r));
    });
  });

  function signOut(keepalive) {
    if (!session) { return; }
    var token = session.token;
    session = null;
    try {
      fetch('/api/v1/auth/logout', {
        method: 'POST', headers: { 'Authorization': 'Bearer ' + token }, credentials: 'omit', keepalive: !!keepalive
      }).catch(function () {});
    } catch (e) { /* the access token expires on its own within minutes */ }
  }

  $('sign-out').addEventListener('click', function () {
    signOut(false);
    show('phone');
    tab('phone');
    say('You are signed out.', 'ok');
  });

  window.addEventListener('pagehide', function () { signOut(true); });

  // ------------------------------------------------------------------ tabs

  function tab(which) {
    $('tab-phone').setAttribute('aria-pressed', which === 'phone' ? 'true' : 'false');
    $('tab-email').setAttribute('aria-pressed', which === 'email' ? 'true' : 'false');
  }

  $('tab-phone').addEventListener('click', function () { tab('phone'); show('phone'); say(''); });
  $('tab-email').addEventListener('click', function () { tab('email'); show('email'); say(''); });

  $('app').hidden = false;
  show('phone');
}());
