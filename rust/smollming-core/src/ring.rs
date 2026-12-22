//! Fixed-capacity ring buffer. It allocates once in [`Ring::new`] and never again,
//! so it is safe to feed from a sampling loop or a draw loop.

#[derive(Debug, Clone)]
pub struct Ring<T: Copy + Default> {
    buf: Vec<T>,
    head: usize,
    len: usize,
}

impl<T: Copy + Default> Ring<T> {
    pub fn new(capacity: usize) -> Self {
        Self {
            buf: vec![T::default(); capacity.max(1)],
            head: 0,
            len: 0,
        }
    }

    pub fn capacity(&self) -> usize {
        self.buf.len()
    }

    pub fn len(&self) -> usize {
        self.len
    }

    pub fn is_empty(&self) -> bool {
        self.len == 0
    }

    pub fn clear(&mut self) {
        self.head = 0;
        self.len = 0;
    }

    /// Appends a value; when full, the oldest value is overwritten.
    pub fn push(&mut self, v: T) {
        let cap = self.buf.len();
        if self.len < cap {
            let idx = (self.head + self.len) % cap;
            self.buf[idx] = v;
            self.len += 1;
        } else {
            self.buf[self.head] = v;
            self.head = (self.head + 1) % cap;
        }
    }

    /// Element `i`, where 0 is the oldest one.
    pub fn get(&self, i: usize) -> Option<T> {
        if i >= self.len {
            return None;
        }
        Some(self.buf[(self.head + i) % self.buf.len()])
    }

    pub fn last(&self) -> Option<T> {
        if self.len == 0 {
            None
        } else {
            self.get(self.len - 1)
        }
    }

    /// Oldest to newest.
    pub fn iter(&self) -> impl Iterator<Item = T> + '_ {
        (0..self.len).map(move |i| self.buf[(self.head + i) % self.buf.len()])
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fills_then_overwrites_oldest() {
        let mut r = Ring::<u32>::new(3);
        assert!(r.is_empty());
        for v in 1..=5 {
            r.push(v);
        }
        assert_eq!(r.len(), 3);
        assert_eq!(r.iter().collect::<Vec<_>>(), vec![3, 4, 5]);
        assert_eq!(r.get(0), Some(3));
        assert_eq!(r.last(), Some(5));
        assert_eq!(r.get(3), None);
    }

    #[test]
    fn clear_resets() {
        let mut r = Ring::<u8>::new(2);
        r.push(1);
        r.push(2);
        r.push(3);
        r.clear();
        assert!(r.is_empty());
        r.push(9);
        assert_eq!(r.iter().collect::<Vec<_>>(), vec![9]);
    }

    #[test]
    fn zero_capacity_is_clamped() {
        let mut r = Ring::<u8>::new(0);
        r.push(7);
        assert_eq!(r.capacity(), 1);
        assert_eq!(r.last(), Some(7));
    }
}
