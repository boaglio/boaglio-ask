// Adds each question and its answer to the page, as in a chat. The server answers with the whole page, the same that a
// browser without JavaScript gets, and only the reply is taken from it. The server doesn't remember the conversation.
const messages = document.getElementById('messages');
const box = document.getElementById('question');
const send = document.querySelector('.ask button');
let sending = false;

function add(text, className) {
    const p = document.createElement('p');
    p.className = className;
    p.textContent = text;
    messages.append(p);
    return p;
}

async function ask(question, url) {
    sending = true;
    send.setAttribute('aria-disabled', 'true');
    document.body.classList.remove('start');
    add(question, 'question');
    const waiting = add(messages.dataset.thinking, 'thinking');
    box.value = '';
    waiting.scrollIntoView({block: 'end'});
    let reply = null;
    try {
        const response = await fetch(url, {method: 'POST', body: new URLSearchParams({question})});
        const page = new DOMParser().parseFromString(await response.text(), 'text/html');
        reply = page.querySelector('.reply');
    } catch (e) {
        console.warn('No answer', e);
    }
    if (reply) {
        waiting.replaceWith(document.importNode(reply, true));
    } else {      // no network, or an error page of the web server
        waiting.remove();
        add(messages.dataset.failed, 'reply error').setAttribute('role', 'alert');
    }
    const last = messages.lastElementChild;
    if (last.classList.contains('error') && !box.value) {
        box.value = question;      // to change it and try again
    }
    last.scrollIntoView({block: 'nearest'});
    send.removeAttribute('aria-disabled');
    sending = false;
}

document.addEventListener('submit', event => {
    event.preventDefault();
    const example = event.submitter && event.submitter.name === 'question';
    const question = (example ? event.submitter.value : box.value).trim();
    if (!sending && question) {
        ask(question, event.target.action);
        if (matchMedia('(hover: hover)').matches) {      // on a phone it would open the keyboard over the answer
            box.focus();
        } else {
            box.blur();
        }
    }
});

// Enter sends and Shift+Enter is a new line; not while an accent or a Japanese word is being composed
box.addEventListener('keydown', event => {
    if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
        event.preventDefault();
        box.form.requestSubmit();
    }
});
