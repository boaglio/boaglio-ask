// The answer takes a few seconds: shows it on the button, and ignores a second click.
// aria-disabled, because the value of a really disabled button (the examples) is not sent.
let sending = false;
document.addEventListener('submit', event => {
    if (sending) {
        event.preventDefault();
        return;
    }
    sending = true;
    const button = event.submitter;
    if (button) {
        button.dataset.text = button.textContent;
        button.textContent = button.dataset.sending;
        button.setAttribute('aria-disabled', 'true');
    }
});
// back button: the browser may show the page as it was, still sending
window.addEventListener('pageshow', () => {
    sending = false;
    document.querySelectorAll('button[aria-disabled]').forEach(button => {
        button.textContent = button.dataset.text;
        button.removeAttribute('aria-disabled');
    });
});
